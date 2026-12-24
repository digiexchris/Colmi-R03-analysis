// Writes what tools/llm-name needs to ask a language model to name functions,
// as one JSON file:
//   - "app": the address ranges of the application, meaning the executable
//     blocks loaded from the image file;
//   - "functions": every function with its name, whether the name is Ghidra's
//     default, its signature, size, callers and callees; for functions in the
//     application also the decompiled C and the data it reads (each address,
//     with the 32-bit word stored there when the memory holds one);
//   - "labels": every named global outside a function, with its size and the
//     first comment on it.
// Reads only; nothing in the program changes.
//
// Headless: -postScript ExportNamingContext.java <out.json>
//@category FOSSRing

import com.google.gson.stream.JsonWriter;
import ghidra.app.decompiler.DecompInterface;
import ghidra.app.decompiler.DecompileResults;
import ghidra.app.script.GhidraScript;
import ghidra.program.model.address.Address;
import ghidra.program.model.address.AddressIterator;
import ghidra.program.model.address.AddressRange;
import ghidra.program.model.address.AddressSet;
import ghidra.program.model.listing.CodeUnit;
import ghidra.program.model.listing.Data;
import ghidra.program.model.listing.Function;
import ghidra.program.model.listing.InstructionIterator;
import ghidra.program.model.listing.Listing;
import ghidra.program.model.mem.Memory;
import ghidra.program.model.mem.MemoryBlock;
import ghidra.program.model.mem.MemoryBlockSourceInfo;
import ghidra.program.model.symbol.Reference;
import ghidra.program.model.symbol.ReferenceManager;
import ghidra.program.model.symbol.SourceType;
import ghidra.program.model.symbol.Symbol;
import ghidra.program.model.symbol.SymbolType;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.TreeMap;
import java.util.TreeSet;

public class ExportNamingContext extends GhidraScript {
    private static final int DECOMPILE_TIMEOUT = 60;
    private static final int COMMENT_LIMIT = 400;

    @Override
    protected void run() throws Exception {
        String[] args = getScriptArgs();
        if (args.length != 1) {
            throw new IllegalArgumentException("usage: ExportNamingContext.java <out.json>");
        }
        Memory memory = currentProgram.getMemory();
        Listing listing = currentProgram.getListing();
        AddressSet app = new AddressSet();
        for (MemoryBlock b : memory.getBlocks()) {
            if (!b.isExecute() || !b.isInitialized()) {
                continue;
            }
            for (MemoryBlockSourceInfo s : b.getSourceInfos()) {
                if (s.getFileBytes().isPresent()) {
                    app.add(s.getMinAddress(), s.getMaxAddress());
                }
            }
        }
        DecompInterface decompiler = new DecompInterface();
        decompiler.openProgram(currentProgram);
        int functions = 0;
        int decompiled = 0;
        int labels = 0;
        try (Writer out = Files.newBufferedWriter(Path.of(args[0]), StandardCharsets.UTF_8);
                JsonWriter w = new JsonWriter(out)) {
            w.setIndent(" ");
            w.beginObject();
            w.name("program").value(currentProgram.getName());
            w.name("app").beginArray();
            for (AddressRange r : app) {
                w.beginArray().value(hex(r.getMinAddress())).value(hex(r.getMaxAddress())).endArray();
            }
            w.endArray();
            w.name("functions").beginArray();
            for (Function f : currentProgram.getFunctionManager().getFunctions(true)) {
                monitor.checkCancelled();
                boolean inApp = app.contains(f.getEntryPoint());
                w.beginObject();
                w.name("entry").value(hex(f.getEntryPoint()));
                w.name("name").value(f.getName(true));
                w.name("default_name").value(f.getSymbol().getSource() == SourceType.DEFAULT);
                w.name("thunk").value(f.isThunk());
                w.name("in_app").value(inApp);
                w.name("signature").value(f.getPrototypeString(false, false));
                w.name("instructions").value(instructions(f));
                w.name("callers").beginArray();
                for (Address c : entries(f.getCallingFunctions(monitor))) {
                    w.value(hex(c));
                }
                w.endArray();
                w.name("callees").beginArray();
                for (Address c : entries(f.getCalledFunctions(monitor))) {
                    w.value(hex(c));
                }
                w.endArray();
                if (inApp) {
                    DecompileResults r = decompiler.decompileFunction(f, DECOMPILE_TIMEOUT, monitor);
                    if (r.decompileCompleted()) {
                        w.name("c").value(r.getDecompiledFunction().getC());
                        decompiled++;
                    } else {
                        w.name("c").nullValue();
                        w.name("decompile_error").value(r.getErrorMessage());
                    }
                    w.name("reads").beginArray();
                    for (var e : reads(f, memory).entrySet()) {
                        w.beginArray().value(hex(e.getKey()));
                        if (e.getValue() == null) {
                            w.nullValue();
                        } else {
                            w.value(String.format("0x%x", e.getValue()));
                        }
                        w.endArray();
                    }
                    w.endArray();
                }
                w.endObject();
                functions++;
            }
            w.endArray();
            w.name("labels").beginArray();
            for (Symbol s : currentProgram.getSymbolTable().getAllSymbols(true)) {
                if (s.getSymbolType() != SymbolType.LABEL || s.isExternal()
                        || s.getSource() == SourceType.DEFAULT || s.getSource() == SourceType.ANALYSIS
                        || !s.getAddress().isMemoryAddress()
                        || getFunctionContaining(s.getAddress()) != null) {
                    continue;
                }
                Data data = listing.getDefinedDataAt(s.getAddress());
                w.beginObject();
                w.name("address").value(hex(s.getAddress()));
                w.name("name").value(s.getName(true));
                w.name("size").value(data == null ? 0 : data.getLength());
                w.name("type").value(data == null ? null : data.getDataType().getName());
                w.name("comment").value(comment(listing, s.getAddress()));
                w.endObject();
                labels++;
            }
            w.endArray();
            w.endObject();
        } finally {
            decompiler.dispose();
        }
        println("naming context: " + functions + " functions (" + decompiled + " decompiled), "
            + labels + " labels -> " + args[0]);
    }

    private static TreeSet<Address> entries(java.util.Set<Function> fs) {
        TreeSet<Address> out = new TreeSet<>();
        for (Function f : fs) {
            out.add(f.getEntryPoint());
        }
        return out;
    }

    private static String hex(Address a) {
        return String.format("0x%x", a.getOffset());
    }

    private int instructions(Function f) {
        int n = 0;
        InstructionIterator it = currentProgram.getListing().getInstructions(f.getBody(), true);
        while (it.hasNext()) {
            it.next();
            n++;
        }
        return n;
    }

    /** The data a function reads or writes: address, and the 32-bit word there if memory holds one. */
    private TreeMap<Address, Long> reads(Function f, Memory memory) {
        TreeMap<Address, Long> out = new TreeMap<>();
        ReferenceManager refs = currentProgram.getReferenceManager();
        AddressIterator from = refs.getReferenceSourceIterator(f.getBody(), true);
        while (from.hasNext()) {
            for (Reference r : refs.getReferencesFrom(from.next())) {
                Address to = r.getToAddress();
                if (!r.isMemoryReference() || !r.getReferenceType().isData() || !to.isMemoryAddress()) {
                    continue;
                }
                Long word = null;
                MemoryBlock b = memory.getBlock(to);
                if (b != null && b.isInitialized()) {
                    try {
                        word = memory.getInt(to) & 0xffffffffL;
                    } catch (Exception e) {
                        word = null;  // the word runs past the end of the block
                    }
                }
                out.put(to, word);
            }
        }
        return out;
    }

    private static String comment(Listing listing, Address a) {
        for (int type : new int[] {CodeUnit.PLATE_COMMENT, CodeUnit.PRE_COMMENT, CodeUnit.EOL_COMMENT}) {
            String c = listing.getComment(type, a);
            if (c != null && !c.isBlank()) {
                return c.length() > COMMENT_LIMIT ? c.substring(0, COMMENT_LIMIT) : c;
            }
        }
        return null;
    }
}
