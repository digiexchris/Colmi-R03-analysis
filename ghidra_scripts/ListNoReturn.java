// Lists functions marked non-returning; with "fix" as argument, clears the
// flag on all of them except those named in the remaining arguments.
//@category BlueX
import ghidra.app.script.GhidraScript;
import ghidra.program.model.listing.Function;
import java.util.Set;

public class ListNoReturn extends GhidraScript {
    @Override
    public void run() throws Exception {
        String[] a = getScriptArgs();
        boolean fix = a.length > 0 && a[0].equals("fix");
        Set<String> keep = Set.of(java.util.Arrays.copyOfRange(a, Math.min(1, a.length), a.length));
        for (Function f : currentProgram.getFunctionManager().getFunctions(true)) {
            if (!f.hasNoReturn()) continue;
            boolean clear = fix && !keep.contains(f.getName());
            println((clear ? "cleared " : "noreturn ") + f.getName() + " @ " + f.getEntryPoint());
            if (clear) f.setNoReturn(false);
        }
    }
}
