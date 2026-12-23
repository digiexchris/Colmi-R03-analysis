// Applies names and plate comments from a tab-separated file, one line per
// address:  address <TAB> name <TAB> plate comment (optional; "\n" = new line)
// Lines starting with '#' and blank lines are skipped.
//
// A name at a function entry renames the function, unless it already has a
// user-defined name (that is kept and reported). Elsewhere the name becomes a
// primary user label. A non-empty comment replaces the plate comment.
//
// "force" as a second argument also replaces existing user-defined names.
//
// Headless: -postScript AnnotateFromTsv.java /path/to/annotations.tsv [force]
//@category FOSSRing

import java.nio.file.Files;
import java.nio.file.Path;

import ghidra.app.script.GhidraScript;
import ghidra.program.model.address.Address;
import ghidra.program.model.listing.CodeUnit;
import ghidra.program.model.listing.Function;
import ghidra.program.model.symbol.SourceType;
import ghidra.program.model.symbol.Symbol;

public class AnnotateFromTsv extends GhidraScript {
    @Override
    protected void run() throws Exception {
        String[] args = getScriptArgs();
        if (args.length < 1 || args.length > 2
                || (args.length == 2 && !"force".equals(args[1]))) {
            throw new IllegalArgumentException("usage: AnnotateFromTsv.java <file.tsv> [force]");
        }
        boolean force = args.length == 2;
        int named = 0;
        int kept = 0;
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
            String name = f[1].trim();
            Function fn = getFunctionAt(a);
            if (fn != null) {
                if (!force && fn.getSymbol().getSource() == SourceType.USER_DEFINED
                        && !fn.getName().equals(name)) {
                    println("kept " + fn.getName() + " at " + a + " (not " + name + ")");
                    kept++;
                } else {
                    fn.setName(name, SourceType.USER_DEFINED);
                    named++;
                }
            } else {
                Symbol s = currentProgram.getSymbolTable().getPrimarySymbol(a);
                if (!force && s != null && s.getSource() == SourceType.USER_DEFINED
                        && !s.getName().equals(name)) {
                    println("kept " + s.getName() + " at " + a + " (not " + name + ")");
                    kept++;
                } else {
                    createLabel(a, name, true, SourceType.USER_DEFINED);
                    named++;
                }
            }
            if (f.length > 2 && !f[2].isBlank()) {
                currentProgram.getListing().setComment(a, CodeUnit.PLATE_COMMENT,
                        f[2].replace("\\n", "\n"));
                comments++;
            }
        }
        println("AnnotateFromTsv: named " + named + ", kept " + kept + ", comments " + comments);
    }
}
