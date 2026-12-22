// Writes a program's memory map, functions, user-named symbols and comments
// to a text file, so analysis can be reviewed and diffed outside Ghidra.
// Headless: -postScript ExportAnnotations.java <out.txt>
//@category BlueX
import ghidra.app.script.GhidraScript;
import ghidra.program.model.listing.*;
import ghidra.program.model.mem.MemoryBlock;
import ghidra.program.model.symbol.*;
import java.io.PrintWriter;

public class ExportAnnotations extends GhidraScript {
    @Override
    public void run() throws Exception {
        String[] args = getScriptArgs();
        try (PrintWriter out = new PrintWriter(args.length > 0 ? args[0] : "annotations.txt")) {
            out.println("# program: " + currentProgram.getName());
            out.println("## memory");
            for (MemoryBlock b : currentProgram.getMemory().getBlocks()) {
                out.printf("%s %s-%s init=%b mapped=%b %s%s%s%s%n", b.getName(), b.getStart(), b.getEnd(),
                    b.isInitialized(), b.isMapped(), b.isRead() ? "r" : "-", b.isWrite() ? "w" : "-",
                    b.isExecute() ? "x" : "-", b.isVolatile() ? " volatile" : "");
            }
            out.println("## functions (name, entry, size, source)");
            for (Function f : currentProgram.getFunctionManager().getFunctions(true)) {
                out.printf("%s %s %d %s%n", f.getName(), f.getEntryPoint(), f.getBody().getNumAddresses(),
                    f.getSymbol().getSource());
            }
            out.println("## user symbols");
            SymbolIterator it = currentProgram.getSymbolTable().getAllSymbols(true);
            while (it.hasNext()) {
                Symbol s = it.next();
                if (s.getSource() == SourceType.USER_DEFINED || s.getSource() == SourceType.IMPORTED) {
                    out.printf("%s %s %s%n", s.getAddress(), s.getSymbolType(), s.getName(true));
                }
            }
            out.println("## comments");
            Listing l = currentProgram.getListing();
            int[] types = {CommentType.PLATE.ordinal(), CommentType.PRE.ordinal(), CommentType.EOL.ordinal(),
                CommentType.POST.ordinal(), CommentType.REPEATABLE.ordinal()};
            for (CommentType t : CommentType.values()) {
                var ai = l.getCommentAddressIterator(t, currentProgram.getMemory(), true);
                while (ai.hasNext()) {
                    var a = ai.next();
                    out.printf("%s %s %s%n", a, t, l.getComment(t, a).replace("\n", " \\n "));
                }
            }
        }
    }
}
