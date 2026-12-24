// Applies function signatures (name, return type, parameter names and types)
// from a tab-separated file, one line per function:
//   address <TAB> C prototype <TAB> plate comment (optional; "\n" = new line)
// for example
//   0x80c520	void QRING_SendShortReply(byte cmd, byte status)
// Lines starting with '#' and blank lines are skipped.
//
// The prototype's name renames the function. A function that already has a
// user-defined name other than the prototype's is left alone and reported,
// and so is an existing plate comment when the line has one; "force" as a
// second argument replaces both. Parameter storage stays dynamic (the
// calling convention decides it), so only names and types are set.
//
// Headless: -postScript ApplySignaturesFromTsv.java /path/to/signatures.tsv [force]
//@category FOSSRing

import ghidra.app.cmd.function.ApplyFunctionSignatureCmd;
import ghidra.app.script.GhidraScript;
import ghidra.app.util.parser.FunctionSignatureParser;
import ghidra.program.model.address.Address;
import ghidra.program.model.data.FunctionDefinitionDataType;
import ghidra.program.model.listing.CodeUnit;
import ghidra.program.model.listing.Function;
import ghidra.program.model.symbol.SourceType;
import java.nio.file.Files;
import java.nio.file.Path;

public class ApplySignaturesFromTsv extends GhidraScript {
    @Override
    protected void run() throws Exception {
        String[] args = getScriptArgs();
        if (args.length < 1 || args.length > 2
                || (args.length == 2 && !"force".equals(args[1]))) {
            throw new IllegalArgumentException("usage: ApplySignaturesFromTsv.java <file.tsv> [force]");
        }
        boolean force = args.length == 2;
        FunctionSignatureParser parser =
            new FunctionSignatureParser(currentProgram.getDataTypeManager(), null);
        int applied = 0;
        int skipped = 0;
        int comments = 0;
        for (String line : Files.readAllLines(Path.of(args[0]))) {
            if (line.isBlank() || line.startsWith("#")) {
                continue;
            }
            String[] f = line.split("\t", -1);
            if (f.length < 2) {
                throw new IllegalArgumentException("bad line: " + line);
            }
            Address a = toAddr(Long.decode(f[0].trim()));
            Function fn = getFunctionAt(a);
            if (fn == null) {
                throw new IllegalArgumentException("no function at " + a + ": " + line);
            }
            FunctionDefinitionDataType sig = parser.parse(fn.getSignature(), f[1].trim());
            if (!force && fn.getSymbol().getSource() == SourceType.USER_DEFINED
                    && !fn.getName().equals(sig.getName())) {
                println("kept " + fn.getName() + " at " + a + " (not " + sig.getName() + ")");
                skipped++;
                continue;
            }
            ApplyFunctionSignatureCmd cmd =
                new ApplyFunctionSignatureCmd(a, sig, SourceType.USER_DEFINED);
            if (!cmd.applyTo(currentProgram, monitor)) {
                throw new IllegalStateException("could not apply " + f[1] + " at " + a + ": "
                    + cmd.getStatusMsg());
            }
            // The command only renames functions that still have a default name.
            if (!fn.getName().equals(sig.getName())) {
                fn.setName(sig.getName(), SourceType.USER_DEFINED);
            }
            applied++;
            if (f.length > 2 && !f[2].isBlank()) {
                String existing = currentProgram.getListing().getComment(CodeUnit.PLATE_COMMENT, a);
                if (existing != null && !existing.isBlank() && !force) {
                    println("kept the plate comment of " + sig.getName() + " at " + a);
                } else {
                    currentProgram.getListing().setComment(a, CodeUnit.PLATE_COMMENT,
                        f[2].replace("\\n", "\n"));
                    comments++;
                }
            }
        }
        println("applied " + applied + " signatures, " + comments + " plate comments, kept "
            + skipped + " existing names");
    }
}
