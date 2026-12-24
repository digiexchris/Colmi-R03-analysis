// Records the result of reviewing the names a language model gave
// (tools/llm-name), from a tab-separated file, one line per function:
//   address <TAB> name or C prototype <TAB> comment
// - "=" keeps the model's name, signature and comment.
// - A bare name renames the function and keeps its signature.
// - A prototype sets the name, return type, and parameter names and types.
// A new comment replaces the model's text; an empty one keeps it. Either way
// the plate comment then says the name was reviewed, and the bookmark in the
// category "Model name review" is removed.
//
// Only functions named by the model, or that still have Ghidra's default name,
// are changed; anything else is reported as SKIPPED. Lines starting with '#'
// and blank lines are ignored. Each line prints REVIEWED, SKIPPED or FAILED.
//
// Headless: -postScript ApplyReviewedNames.java /path/to/reviewed.tsv YYYY-MM-DD
//@category FOSSRing

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;

import ghidra.app.cmd.function.ApplyFunctionSignatureCmd;
import ghidra.app.script.GhidraScript;
import ghidra.app.util.parser.FunctionSignatureParser;
import ghidra.program.model.address.Address;
import ghidra.program.model.data.FunctionDefinitionDataType;
import ghidra.program.model.listing.Bookmark;
import ghidra.program.model.listing.CodeUnit;
import ghidra.program.model.listing.Function;
import ghidra.program.model.symbol.SourceType;

public class ApplyReviewedNames extends GhidraScript {
    static final String REVIEW_CATEGORY = "Model name review";
    static final Pattern MODEL_TEXT = Pattern.compile("Named by language model ([^\\n]*?)\\), confidence "
        + "(\\w+)(; needs review)?\\.");
    static final Pattern MODEL_COMMENT = Pattern.compile("[^\\n]*\\n?[^\\n]*Named by language model [^\\n]*");

    @Override
    protected void run() throws Exception {
        String[] args = getScriptArgs();
        if (args.length != 2) {
            throw new IllegalArgumentException("usage: ApplyReviewedNames.java <reviewed.tsv> <date>");
        }
        String reviewed = "Reviewed against the code " + args[1] + ".";
        FunctionSignatureParser parser =
            new FunctionSignatureParser(currentProgram.getDataTypeManager(), null);
        int done = 0;
        int skipped = 0;
        int failed = 0;
        for (String line : Files.readAllLines(Path.of(args[0]))) {
            if (line.isBlank() || line.startsWith("#")) {
                continue;
            }
            String[] f = line.split("\t", -1);
            if (f.length != 3) {
                throw new IllegalArgumentException("bad line (want 3 fields): " + line);
            }
            Address a = toAddr(Long.decode(f[0].trim()));
            String want = f[1].trim();
            Function fn = getFunctionAt(a);
            if (fn == null) {
                println("FAILED " + f[0] + " no function there");
                failed++;
                continue;
            }
            String plate = currentProgram.getListing().getComment(CodeUnit.PLATE_COMMENT, a);
            boolean byModel = plate != null && MODEL_TEXT.matcher(plate).find();
            if (!byModel && fn.getSymbol().getSource() != SourceType.DEFAULT) {
                println("SKIPPED " + f[0] + " " + fn.getName() + " wasn't named by a model");
                skipped++;
                continue;
            }
            if (want.equals("=") && !byModel) {
                println("FAILED " + f[0] + " has no model name to keep");
                failed++;
                continue;
            }
            try {
                if (want.contains("(")) {
                    FunctionDefinitionDataType sig = parser.parse(fn.getSignature(), want);
                    ApplyFunctionSignatureCmd cmd =
                        new ApplyFunctionSignatureCmd(a, sig, SourceType.USER_DEFINED);
                    if (!cmd.applyTo(currentProgram, monitor)) {
                        println("FAILED " + f[0] + " " + cmd.getStatusMsg());
                        failed++;
                        continue;
                    }
                    // The command only renames functions that still have a default name.
                    if (!fn.getName().equals(sig.getName())) {
                        fn.setName(sig.getName(), SourceType.USER_DEFINED);
                    }
                    if (fn.getCallingConventionName()
                            .equals(Function.UNKNOWN_CALLING_CONVENTION_STRING)) {
                        // A stored signature with no convention makes the decompiler warn on every use.
                        fn.setCallingConvention(currentProgram.getCompilerSpec()
                            .getDefaultCallingConvention().getName());
                    }
                } else if (!want.equals("=")) {
                    fn.setName(want, SourceType.USER_DEFINED);
                }
            } catch (Exception e) {
                println("FAILED " + f[0] + " " + e.getMessage());
                failed++;
                continue;
            }
            String text = f[2].trim().replace("\\n", "\n");
            if (byModel && text.isEmpty()) {
                plate = MODEL_TEXT.matcher(plate)
                    .replaceAll("Named by language model $1). " + reviewed);
            } else {
                String mine = (text + "\n" + reviewed + " Inferred from static analysis.").trim();
                plate = byModel
                    ? MODEL_COMMENT.matcher(plate).replaceAll(
                        java.util.regex.Matcher.quoteReplacement(mine))
                    : plate == null || plate.isBlank() ? mine : plate + "\n\n" + mine;
            }
            currentProgram.getListing().setComment(a, CodeUnit.PLATE_COMMENT, plate);
            for (Bookmark b : currentProgram.getBookmarkManager().getBookmarks(a)) {
                if (REVIEW_CATEGORY.equals(b.getCategory())) {
                    currentProgram.getBookmarkManager().removeBookmark(b);
                }
            }
            println("REVIEWED " + f[0] + " " + fn.getName());
            done++;
        }
        println("reviewed names: " + done + " done, " + skipped + " skipped, " + failed + " failed");
    }
}
