// Applies function names and signatures proposed by a language model
// (tools/llm-name), from a tab-separated file, one line per function:
//   address <TAB> C prototype <TAB> plate comment <TAB> review (1 or 0)
// The plate comment's "\n" is a new line; tools/llm-name ends it with where
// the name came from. An existing plate comment is kept, and the new text is
// added below it. A function marked for review also gets a Note bookmark in
// the category "Model name review", so the names to check can be listed in
// Ghidra's Bookmarks window.
//
// Only functions that still have Ghidra's default name are changed, so a name
// someone gave by hand is never replaced. Each line prints APPLIED, SKIPPED or
// FAILED with the address, and a failed line doesn't stop the others.
//
// Headless: -postScript ApplyModelNames.java /path/to/names.tsv
//@category FOSSRing

import ghidra.app.cmd.function.ApplyFunctionSignatureCmd;
import ghidra.app.script.GhidraScript;
import ghidra.app.util.parser.FunctionSignatureParser;
import ghidra.program.model.address.Address;
import ghidra.program.model.data.FunctionDefinitionDataType;
import ghidra.program.model.listing.BookmarkType;
import ghidra.program.model.listing.CodeUnit;
import ghidra.program.model.listing.Function;
import ghidra.program.model.symbol.SourceType;
import java.nio.file.Files;
import java.nio.file.Path;

public class ApplyModelNames extends GhidraScript {
    static final String REVIEW_CATEGORY = "Model name review";

    @Override
    protected void run() throws Exception {
        String[] args = getScriptArgs();
        if (args.length != 1) {
            throw new IllegalArgumentException("usage: ApplyModelNames.java <names.tsv>");
        }
        FunctionSignatureParser parser =
            new FunctionSignatureParser(currentProgram.getDataTypeManager(), null);
        int applied = 0;
        int skipped = 0;
        int failed = 0;
        for (String line : Files.readAllLines(Path.of(args[0]))) {
            if (line.isBlank() || line.startsWith("#")) {
                continue;
            }
            String[] f = line.split("\t", -1);
            if (f.length != 4) {
                throw new IllegalArgumentException("bad line (want 4 fields): " + line);
            }
            Address a = toAddr(Long.decode(f[0].trim()));
            Function fn = getFunctionAt(a);
            if (fn == null) {
                println("FAILED " + f[0] + " no function there");
                failed++;
                continue;
            }
            if (fn.getSymbol().getSource() != SourceType.DEFAULT) {
                println("SKIPPED " + f[0] + " already named " + fn.getName());
                skipped++;
                continue;
            }
            try {
                FunctionDefinitionDataType sig = parser.parse(fn.getSignature(), f[1].trim());
                ApplyFunctionSignatureCmd cmd =
                    new ApplyFunctionSignatureCmd(a, sig, SourceType.USER_DEFINED);
                if (!cmd.applyTo(currentProgram, monitor)) {
                    println("FAILED " + f[0] + " " + cmd.getStatusMsg());
                    failed++;
                    continue;
                }
                if (fn.getCallingConventionName().equals(Function.UNKNOWN_CALLING_CONVENTION_STRING)) {
                    // A stored signature with no convention makes the decompiler warn on every use.
                    fn.setCallingConvention(
                        currentProgram.getCompilerSpec().getDefaultCallingConvention().getName());
                }
            } catch (Exception e) {
                println("FAILED " + f[0] + " " + e.getMessage());
                failed++;
                continue;
            }
            String text = f[2].replace("\\n", "\n");
            String existing = currentProgram.getListing().getComment(CodeUnit.PLATE_COMMENT, a);
            if (existing != null && !existing.isBlank()) {
                text = existing + "\n\n" + text;
            }
            currentProgram.getListing().setComment(a, CodeUnit.PLATE_COMMENT, text);
            if ("1".equals(f[3].trim())) {
                currentProgram.getBookmarkManager().setBookmark(a, BookmarkType.NOTE, REVIEW_CATEGORY,
                    "Check the name and signature a language model gave this function");
            }
            println("APPLIED " + f[0] + " " + fn.getName());
            applied++;
        }
        println("model names: " + applied + " applied, " + skipped + " skipped, " + failed + " failed");
    }
}
