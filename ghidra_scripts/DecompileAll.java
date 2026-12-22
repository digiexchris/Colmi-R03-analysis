// Decompiles every function in the given address range to one C file, each
// preceded by its entry address, for searching and review outside Ghidra.
// Headless: -postScript DecompileAll.java <out.c> [start end]
//@category BlueX
import ghidra.app.decompiler.*;
import ghidra.app.script.GhidraScript;
import ghidra.program.model.listing.Function;
import java.io.PrintWriter;

public class DecompileAll extends GhidraScript {
    @Override
    public void run() throws Exception {
        String[] a = getScriptArgs();
        long lo = a.length > 2 ? Long.decode(a[1]) : 0, hi = a.length > 2 ? Long.decode(a[2]) : Long.MAX_VALUE;
        DecompInterface d = new DecompInterface();
        d.openProgram(currentProgram);
        int n = 0;
        try (PrintWriter out = new PrintWriter(a[0])) {
            for (Function f : currentProgram.getFunctionManager().getFunctions(true)) {
                long e = f.getEntryPoint().getOffset();
                if (e < lo || e > hi) continue;
                DecompileResults r = d.decompileFunction(f, 60, monitor);
                out.printf("//==== %s @ %s (callers: %d)%n", f.getName(), f.getEntryPoint(),
                    f.getCallingFunctions(monitor).size());
                out.println(r.decompileCompleted() ? r.getDecompiledFunction().getC() : "// decompile failed: " + r.getErrorMessage());
                n++;
            }
        }
        println("decompiled " + n + " functions");
    }
}
