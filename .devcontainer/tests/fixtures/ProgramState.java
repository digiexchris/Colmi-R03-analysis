// Test fixture for ghidra-project.bats: writes everything a rebuild must
// reproduce, one sorted line per item, to <out>: functions (signature source,
// prototype, call fixup, local variables), instruction overrides, every
// reference of every kind with its source, symbols and namespaces with their
// kinds and sources, comments, data, bookmarks, the program trees in order, the
// analysis flags and other Program Information, the memory layout (every
// block, how it is backed, its bytes, and the file bytes behind it with any
// changes), and every function decompiled.
// Headless: -postScript ProgramState.java <out>
//@category FOSSRing.Tests

import ghidra.app.decompiler.DecompInterface;
import ghidra.app.decompiler.DecompileResults;
import ghidra.app.script.GhidraScript;
import java.util.HexFormat;
import java.security.MessageDigest;
import ghidra.program.model.mem.MemoryBlockSourceInfo;
import ghidra.program.model.mem.Memory;
import ghidra.program.database.mem.FileBytes;
import ghidra.framework.options.Options;
import ghidra.program.model.address.Address;
import ghidra.program.model.listing.CommentType;
import ghidra.program.model.listing.Data;
import ghidra.program.model.listing.DataIterator;
import ghidra.program.model.listing.FlowOverride;
import ghidra.program.model.listing.Function;
import ghidra.program.model.listing.Group;
import ghidra.program.model.listing.Instruction;
import ghidra.program.model.listing.Listing;
import ghidra.program.model.listing.Program;
import ghidra.program.model.mem.MemoryBlock;
import ghidra.program.model.listing.ProgramModule;
import ghidra.program.model.symbol.Namespace;
import ghidra.program.model.symbol.Reference;
import ghidra.program.model.symbol.ReferenceManager;
import ghidra.program.model.symbol.SourceType;
import ghidra.program.model.symbol.Symbol;
import ghidra.program.model.symbol.SymbolIterator;
import ghidra.program.model.symbol.SymbolType;
import ghidra.program.model.listing.Bookmark;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;

public class ProgramState extends GhidraScript {
    @Override
    public void run() throws Exception {
        List<String> out = new ArrayList<>();
        functions(out);
        instructions(out);
        references(out);
        symbols(out);
        namespaces(out);
        comments(out);
        dataAndBookmarks(out);
        for (String tree : currentProgram.getListing().getTreeNames()) {
            tree(out, tree, currentProgram.getListing().getRootModule(tree), "");
        }
        Options info = currentProgram.getOptions(Program.PROGRAM_INFO);
        for (String name : info.getOptionNames()) {
            if (!name.startsWith("Analysis Times")) {
                out.add("PROGOPT " + name + " = " + info.getValueAsString(name));
            }
        }
        memory(out);
        Collections.sort(out);
        // Decompiled lines keep their order within a function, after the rest.
        List<String> c = decompiled();
        try (PrintWriter w = new PrintWriter(getScriptArgs()[0], StandardCharsets.UTF_8)) {
            for (String line : out) {
                w.println(line);
            }
            for (String line : c) {
                w.println(line);
            }
        }
        println("PROGRAM STATE " + out.size() + " lines, " + c.size() + " decompiled lines");
    }

    private void functions(List<String> out) {
        for (Function f : currentProgram.getFunctionManager().getFunctions(true)) {
            out.add("FUNC " + f.getEntryPoint() + " " + path(f.getParentNamespace()) + " :: " + f.getName()
                + " body=" + f.getBody().toString().replace(" ", "") + " src=" + f.getSignatureSource()
                + " proto=" + f.getPrototypeString(false, false) + " cc=" + f.getCallingConventionName()
                + " noret=" + f.hasNoReturn() + " inline=" + f.isInline() + " custom=" + f.hasCustomVariableStorage()
                + " fixup=" + f.getCallFixup() + " vars=" + Arrays.toString(f.getLocalVariables()));
        }
    }

    private void instructions(List<String> out) {
        for (Instruction i : currentProgram.getListing().getInstructions(true)) {
            if (i.getFlowOverride() != FlowOverride.NONE) {
                out.add("FLOW " + i.getAddress() + " " + i.getFlowOverride());
            }
            if (i.isFallThroughOverridden()) {
                out.add("FALLTHRU " + i.getAddress() + " " + i.getFallThrough());
            }
            if (i.isLengthOverridden()) {
                out.add("LENGTH " + i.getAddress() + " " + i.getLength());
            }
        }
    }

    private void references(List<String> out) {
        ReferenceManager refs = currentProgram.getReferenceManager();
        for (Address from : refs.getReferenceSourceIterator(currentProgram.getMemory(), true)) {
            for (Reference r : refs.getReferencesFrom(from)) {
                if (!inMemory(from)) {
                    continue;
                }
                out.add("REF " + r.getFromAddress() + " -> " + r.getToAddress() + " " + r.getReferenceType()
                    + " op=" + r.getOperandIndex() + " " + r.getSource() + (r.isPrimary() ? " primary" : ""));
            }
        }
    }

    private void symbols(List<String> out) {
        for (Symbol s : currentProgram.getSymbolTable().getAllSymbols(true)) {
            if (s.getSource() != SourceType.DEFAULT && (!s.getAddress().isMemoryAddress() || inMemory(s.getAddress()))) {
                out.add("SYM " + s.getAddress() + " " + path(s.getParentNamespace()) + " :: " + s.getName() + " "
                    + s.getSymbolType() + " " + s.getSource() + (s.isPrimary() ? " primary" : ""));
            }
        }
    }

    // Every namespace, empty ones too, found by walking down from the global one.
    private void namespaces(List<String> out) {
        ArrayDeque<Symbol> queue = new ArrayDeque<>();
        queue.add(currentProgram.getGlobalNamespace().getSymbol());
        while (!queue.isEmpty()) {
            for (SymbolIterator it = currentProgram.getSymbolTable().getChildren(queue.poll()); it.hasNext();) {
                Symbol c = it.next();
                SymbolType t = c.getSymbolType();
                if (t == SymbolType.NAMESPACE || t == SymbolType.CLASS || t == SymbolType.LIBRARY) {
                    out.add("NS " + path((Namespace) c.getObject()) + " " + c.getSource());
                }
                if (t == SymbolType.NAMESPACE || t == SymbolType.CLASS || t == SymbolType.FUNCTION) {
                    queue.add(c);
                }
            }
        }
    }

    private void comments(List<String> out) {
        Listing listing = currentProgram.getListing();
        for (Address a : listing.getCommentAddressIterator(currentProgram.getMemory(), true)) {
            for (CommentType t : CommentType.values()) {
                String c = listing.getComment(t, a);
                if (c != null && inMemory(a)) {
                    out.add("CMT " + a + " " + t + " " + c.replace("\n", "\\n"));
                }
            }
        }
    }

    private void dataAndBookmarks(List<String> out) {
        for (DataIterator it = currentProgram.getListing().getDefinedData(true); it.hasNext();) {
            Data d = it.next();
            if (!inMemory(d.getAddress())) {
                continue;
            }
            out.add("DATA " + d.getAddress() + " " + d.getDataType().getPathName() + " len=" + d.getLength());
        }
        for (Iterator<Bookmark> it = currentProgram.getBookmarkManager().getBookmarksIterator(); it.hasNext();) {
            Bookmark b = it.next();
            if (!inMemory(b.getAddress())) {
                continue;
            }
            out.add("BOOK " + b.getAddress() + " " + b.getTypeString() + "/" + b.getCategory() + ": " + b.getComment());
        }
    }

    private boolean inMemory(Address a) {
        return currentProgram.getMemory().getBlock(a) != null;
    }

    private void memory(List<String> out) throws Exception {
        Memory memory = currentProgram.getMemory();
        out.add("IMAGEBASE " + currentProgram.getImageBase());
        for (MemoryBlock b : memory.getBlocks()) {
            List<String> pieces = new ArrayList<>();
            for (MemoryBlockSourceInfo i : b.getSourceInfos()) {
                pieces.add(i.getMinAddress() + "-" + i.getMaxAddress()
                    + i.getFileBytes().map(f -> " file " + f.getFilename() + "@" + i.getFileBytesOffset()).orElse("")
                    + i.getMappedRange().map(r -> " maps " + r).orElse("")
                    + i.getByteMappingScheme().map(s -> " " + s).orElse(""));
            }
            out.add("MEMBLOCK " + b.getName() + " " + b.getStart() + "-" + b.getEnd() + " " + b.getType()
                + " init=" + b.isInitialized() + " loaded=" + b.isLoaded() + " overlay=" + b.isOverlay()
                + " " + (b.isRead() ? "r" : "-") + (b.isWrite() ? "w" : "-") + (b.isExecute() ? "x" : "-")
                + " volatile=" + b.isVolatile() + " artificial=" + b.isArtificial() + " source=" + b.getSourceName()
                + " comment=" + b.getComment() + " pieces=" + pieces);
            if (b.isInitialized()) {
                byte[] bytes = new byte[(int) b.getSize()];
                b.getBytes(b.getStart(), bytes);
                out.add("MEMBYTES " + b.getName() + " " + sha256(bytes));
            }
        }
        for (FileBytes f : memory.getAllFileBytes()) {
            byte[] original = new byte[(int) f.getSize()];
            byte[] modified = new byte[(int) f.getSize()];
            f.getOriginalBytes(0, original);
            f.getModifiedBytes(0, modified);
            List<String> changes = new ArrayList<>();
            for (int i = 0; i < original.length; i++) {
                if (original[i] != modified[i]) {
                    changes.add(Integer.toHexString(i) + ":" + (original[i] & 0xff) + ">" + (modified[i] & 0xff));
                }
            }
            out.add("FILEBYTES " + f.getFilename() + " offset=" + f.getFileOffset() + " size=" + f.getSize()
                + " original=" + sha256(original) + " changes=" + changes);
        }
    }

    private static String sha256(byte[] b) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));
    }

    private List<String> decompiled() {
        List<String> c = new ArrayList<>();
        DecompInterface dec = new DecompInterface();
        dec.openProgram(currentProgram);
        for (Function f : currentProgram.getFunctionManager().getFunctions(true)) {
            DecompileResults r = dec.decompileFunction(f, 60, monitor);
            String text = r.getDecompiledFunction() == null ? "failed: " + r.getErrorMessage()
                : r.getDecompiledFunction().getC();
            for (String line : text.split("\n")) {
                c.add("C " + f.getEntryPoint() + " " + line);
            }
        }
        dec.dispose();
        return c;
    }

    private static void tree(List<String> out, String tree, ProgramModule module, String path) {
        List<String> names = new ArrayList<>();
        for (Group g : module.getChildren()) {
            names.add(g.getName());
        }
        out.add("TREE " + tree + " / " + path + " : " + String.join(", ", names));
        for (Group g : module.getChildren()) {
            if (g instanceof ProgramModule) {
                tree(out, tree, (ProgramModule) g, path + "/" + g.getName());
            }
        }
    }

    // A namespace path with each part's kind, functions by entry address.
    private static String path(Namespace ns) {
        String p = "";
        for (Namespace n = ns; n != null && !n.isGlobal(); n = n.getParentNamespace()) {
            String part = n instanceof Function ? "@" + ((Function) n).getEntryPoint()
                : n.getSymbol().getSymbolType() + ":" + n.getName();
            p = p.isEmpty() ? part : part + "::" + p;
        }
        return p.isEmpty() ? "Global" : p;
    }
}
