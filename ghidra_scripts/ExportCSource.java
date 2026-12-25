// Exports a program's decompiled functions with everything needed to split them
// into compilable C files: one JSON object per function (code, prototype,
// callers, callees), every global the code uses, and a header with the types.
// tools/ghidra-decompile turns the result into source files.
// Only functions whose entry point is in one of the address ranges are exported.
// Headless: -postScript ExportCSource.java <out-dir> <start> <end> [<start> <end> ...]
//@category BlueX
import com.google.gson.Gson;
import ghidra.app.decompiler.*;
import ghidra.app.script.GhidraScript;
import ghidra.program.model.address.Address;
import ghidra.program.model.data.*;
import ghidra.program.model.listing.*;
import ghidra.program.model.mem.MemoryBlock;
import ghidra.program.model.pcode.*;
import ghidra.program.model.symbol.*;
import java.io.*;
import java.util.*;
import java.util.regex.*;

public class ExportCSource extends GhidraScript {
    private final Map<String, DataType> types = new LinkedHashMap<>();
    private final Gson gson = new Gson();
    private final Map<String, Map<String, Object>> globals = new TreeMap<>();
    private final Set<String> looked = new HashSet<>();
    private String[] args;

    /** Whether an address is in one of the ranges given as arguments 1 and up. */
    private boolean wanted(long at) {
        for (int i = 1; i + 1 < args.length; i += 2) {
            if (at >= Long.decode(args[i]) && at <= Long.decode(args[i + 1])) return true;
        }
        return false;
    }

    private void addGlobal(String name, Address at, DataType t, int size) {
        use(t);
        MemoryBlock b = currentProgram.getMemory().getBlock(at);
        Map<String, Object> g = new LinkedHashMap<>();
        g.put("address", at.getOffset());
        g.put("name", name);
        g.put("declaration", new Cdecl().of(t, name));
        g.put("size", size);
        g.put("block", b == null ? null : b.getName());
        globals.putIfAbsent(name, g);
    }

    /** Adds data the code names only through its address, which the decompiler doesn't list as a global. */
    private void addNamedData(String code) {
        Matcher m = Pattern.compile("[A-Za-z_]\\w*").matcher(code);
        while (m.find()) {
            String name = m.group();
            if (!looked.add(name) || globals.containsKey(name)) continue;
            if (name.startsWith("switch") || name.startsWith("caseD_")) continue;  // Ghidra's switch labels
            for (Symbol s : currentProgram.getSymbolTable().getSymbols(name)) {
                if (s.getSymbolType() != SymbolType.LABEL || !s.getAddress().isMemoryAddress()) continue;
                Data data = getDataAt(s.getAddress());
                boolean typed = data != null && data.isDefined();
                addGlobal(name, s.getAddress(), typed ? data.getDataType() : DataType.DEFAULT, typed ? data.getLength() : 1);
                break;
            }
        }
    }

    private void use(DataType t) {
        while (t instanceof Pointer || t instanceof Array) {
            t = t instanceof Pointer ? ((Pointer) t).getDataType() : ((Array) t).getDataType();
        }
        if (t != null) types.putIfAbsent(t.getPathName(), t);
    }

    private void useSignature(Function f) {
        use(f.getReturnType());
        for (Parameter p : f.getParameters()) use(p.getDataType());
    }

    @Override
    public void run() throws Exception {
        args = getScriptArgs();
        if (args.length < 3 || args.length % 2 == 0) {
            throw new IllegalArgumentException("usage: ExportCSource.java <out-dir> <start> <end> [<start> <end> ...]");
        }
        File dir = new File(args[0]);
        DecompInterface d = new DecompInterface();
        DecompileOptions o = new DecompileOptions();
        o.grabFromProgram(currentProgram);  // respects read-only memory: literal pools become constants
        d.setOptions(o);
        d.openProgram(currentProgram);

        Map<String, Map<String, Object>> externals = new TreeMap<>();
        int n = 0, failed = 0;
        try (PrintWriter out = new PrintWriter(new File(dir, "functions.jsonl"), "UTF-8")) {
            for (Function f : currentProgram.getFunctionManager().getFunctions(true)) {
                long e = f.getEntryPoint().getOffset();
                if (!wanted(e)) continue;
                Map<String, Object> r = new LinkedHashMap<>();
                r.put("address", e);
                r.put("name", f.getName());
                r.put("qualified", f.getName(true));
                r.put("size", f.getBody().getNumAddresses());
                r.put("thunk", f.isThunk());
                r.put("comment", f.getComment());
                List<Long> callers = new ArrayList<>(), callees = new ArrayList<>();
                for (Function c : f.getCallingFunctions(monitor)) callers.add(c.getEntryPoint().getOffset());
                for (Function c : f.getCalledFunctions(monitor)) {
                    long at = c.getEntryPoint().getOffset();
                    callees.add(at);
                    if (!wanted(at)) {
                        Map<String, Object> x = new LinkedHashMap<>();
                        x.put("address", at);
                        x.put("name", c.getName());
                        x.put("prototype", c.getPrototypeString(true, false));
                        externals.put(c.getName() + "@" + at, x);
                        useSignature(c);
                    }
                }
                r.put("callers", callers);
                r.put("callees", callees);
                useSignature(f);
                DecompileResults res = d.decompileFunction(f, 120, monitor);
                if (res.decompileCompleted()) {
                    r.put("prototype", res.getDecompiledFunction().getSignature());
                    String code = res.getDecompiledFunction().getC();
                    r.put("code", code);
                    HighFunction hf = res.getHighFunction();
                    Iterator<HighSymbol> it = hf.getLocalSymbolMap().getSymbols();
                    while (it.hasNext()) use(it.next().getDataType());
                    it = hf.getGlobalSymbolMap().getSymbols();
                    while (it.hasNext()) {
                        HighSymbol s = it.next();
                        Address at = s.getStorage().getMinAddress();
                        if (at == null || s instanceof HighFunctionSymbol) continue;
                        addGlobal(s.getName(), at, s.getDataType(), s.getSize());
                    }
                    addNamedData(code);
                } else {
                    r.put("prototype", f.getPrototypeString(true, false));
                    r.put("error", res.getErrorMessage());
                    failed++;
                }
                out.println(gson.toJson(r));
                n++;
            }
        }
        write(dir, "globals.json", globals.values());
        write(dir, "externals.json", externals.values());
        try (PrintWriter out = new PrintWriter(new File(dir, "types.h"), "UTF-8")) {
            DataTypeWriter w = new DataTypeWriter(currentProgram.getDataTypeManager(), out);
            w.write(new ArrayList<>(types.values()), monitor);
        }
        println("exported " + n + " functions, " + failed + " failed, " + globals.size() + " globals");
    }

    private void write(File dir, String name, Object value) throws IOException {
        try (PrintWriter out = new PrintWriter(new File(dir, name), "UTF-8")) {
            out.println(gson.toJson(value));
        }
    }

    /** C declarator for a variable of a (possibly array or pointer-to-array) type. */
    private static class Cdecl {
        String of(DataType t, String inner) {
            if (t instanceof Array) {
                Array r = (Array) t;
                return of(r.getDataType(), inner + "[" + r.getNumElements() + "]");
            }
            if (t instanceof Pointer && ((Pointer) t).getDataType() != null) {
                DataType to = ((Pointer) t).getDataType();
                return of(to, to instanceof Array ? "(*" + inner + ")" : "*" + inner);
            }
            return (t instanceof Pointer ? "void *" : t.getName() + " ") + inner;
        }
    }
}
