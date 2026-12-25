// Writes <outdir>/<project folder>/<program>.sidecar: what Ghidra's XML export
// leaves out but a rebuild needs to reproduce the program exactly. One sorted
// line per item, so it diffs cleanly in git:
//   SIGSRC <entry> <source>                 every function's signature source
//   FUNCBODY <entry> <source> <ranges> <name>
//                                           functions the XML loader can get wrong:
//                                           those whose entry isn't an instruction
//                                           (placeholders in memory with no bytes),
//                                           which it can fail to create, and those
//                                           that start with a jump inside
//                                           themselves, which it turns into a thunk
//                                           of a second function at the jump's
//                                           target; ranges are start-end pairs
//                                           joined by ","
//   SIGNATURE <entry> :: <custom storage> :: <varargs> :: <calling convention> :: <return> :: <parameter> :: ...
//                                           every stored signature, exactly: the XML
//                                           keeps it only as C text, which can fail
//                                           to parse back (an ambiguous type name).
//                                           <return> is <type category> | <type> |
//                                           <storage>; a parameter is <name> |
//                                           <type category> | <type> | <name source> |
//                                           <storage>. Storage is written only for
//                                           custom storage ("-" otherwise), and
//                                           automatic parameters (this) are left out
//   PURGE <entry> <bytes>                   stack purge sizes that aren't unknown (the
//                                           export drops them as unused on ARM, but
//                                           they're stored)
//   FIXUP <entry> <name>                    call fixups (calls replaced by injected p-code)
//   FLOW <address> <override>               instruction flow overrides
//   REF <from> <to> <type>:<id> <operand> <primary>   references found by analysis
//   OVREF <from> <to> <type>:<id> <operand> <source> <primary>
//                                           every reference from an overlay block,
//                                           which the XML export leaves out
//   OVCMT <address> <comment type> <text>   every comment in an overlay block; the
//                                           XML export keeps only the first of each
//                                           block
//   STKREF <from> <offset> <type>:<id> <operand> <source> <primary>
//                                           every stack reference (the XML loader
//                                           reruns stack analysis, which doesn't
//                                           reproduce them exactly)
//   VARS <entry> [<name>@<storage>,...]     every function's local variables, so a
//                                           rebuild can remove ones that stack
//                                           analysis invents
//   NS <namespace> <source>                 every namespace and class, empty ones too
//   TREE <tree> :: <module path> :: <child> :: ...
//                                           the order of every module's children in
//                                           each program tree; the XML loader adds
//                                           them in a different order. The module
//                                           path is its names below the root,
//                                           joined by "/" (empty for the root)
//   PROGOPT <true|false> <name>             the Program Information flags the XML
//                                           loader resets ("Analyzed" and
//                                           "Should Ask To Analyze")
//   SYM <address> <type>:<id> <source> <primary> <namespace> :: <name> :: <namespace as text>
//                                           symbols outside the global namespace
//                                           or created by analysis; the text form
//                                           is the path as the XML writes it, which
//                                           names the lookalike namespace the XML
//                                           loader makes when it can't find a
//                                           function by name
//   BLOCK <start> <length> <perm> <volatile> <artificial> <pieces> :: <name> :: <overlay space> :: <source name> :: <comment>
//                                           every memory block, as it is built: the
//                                           XML can't describe file-backed or
//                                           byte-mapped blocks. start is in the
//                                           base address space (with its space
//                                           name); pieces are joined by "," as
//                                           <offset in block>+<length>=<kind>, kind
//                                           file:<id>:<offset in file bytes>,
//                                           mapped:<source>:<bytes>:<source bytes>,
//                                           bitmapped:<source>, init (contents in
//                                           the XML) or uninit
//   FILEBYTES <id> <file offset> <size> <SHA-256 of the original bytes> :: <file name>
//                                           the original file bytes blocks are
//                                           loaded from, numbered in order
//   FBORIG <id> <offset> <hex>              original bytes the program has since
//                                           changed (the XML has the changed ones)
//   FBRAW <id> <offset> <hex>               original bytes no block shows, which the
//                                           XML therefore doesn't carry
// Text fields write a backslash as \\, a line break as \n and a missing
// value as \N. Hex runs are at most 64 bytes.
// A namespace path is written outermost first, joined by "::". A function in
// it is written as @<entry>, because a default function name (FUN_...) is not
// stored and can't be looked up; a class as class:<name>; a plain namespace
// by its name; the global namespace as Global.
// Read back by ApplySidecar.java. Run by tools/ghidra-project after
// ExportProgramXml.java. Headless: -postScript ExportSidecar.java <outdir>
//@category FOSSRing
import ghidra.app.script.GhidraScript;
import ghidra.program.model.address.Address;
import ghidra.program.model.address.AddressRange;
import ghidra.program.model.address.AddressSpace;
import ghidra.program.model.address.OverlayAddressSpace;
import ghidra.program.database.mem.FileBytes;
import ghidra.program.database.mem.ByteMappingScheme;
import ghidra.program.model.mem.Memory;
import ghidra.program.model.mem.MemoryBlockSourceInfo;
import ghidra.program.model.mem.MemoryBlockType;
import java.security.MessageDigest;
import java.util.Arrays;
import ghidra.program.model.listing.FlowOverride;
import ghidra.program.model.listing.CommentType;
import ghidra.framework.options.Options;
import ghidra.program.model.listing.Function;
import ghidra.program.model.listing.Group;
import ghidra.program.model.listing.ProgramModule;
import ghidra.program.model.mem.MemoryBlock;
import ghidra.program.model.listing.Program;
import ghidra.program.model.listing.Instruction;
import ghidra.program.model.listing.Variable;
import ghidra.program.model.symbol.Namespace;
import ghidra.program.model.symbol.Reference;
import ghidra.program.model.symbol.ReferenceManager;
import ghidra.program.model.symbol.SourceType;
import ghidra.program.model.symbol.StackReference;
import ghidra.program.model.symbol.Symbol;
import ghidra.program.model.symbol.SymbolIterator;
import ghidra.program.model.symbol.SymbolType;
import java.io.File;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class ExportSidecar extends GhidraScript {
    static final String[] PROGRAM_FLAGS = {"Analyzed", "Should Ask To Analyze"};

    /** Whether the XML loader can create this function wrongly; see FUNCBODY above. */
    static boolean loaderNeedsBody(Function f) {
        Instruction first = f.getProgram().getListing().getInstructionAt(f.getEntryPoint());
        if (first == null) {
            return true;
        }
        if (f.isThunk() || !first.getFlowType().isJump() || first.getFlowType().isConditional()) {
            return false;
        }
        for (Address target : first.getFlows()) {
            if (f.getBody().contains(target)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public void run() throws Exception {
        String[] args = getScriptArgs();
        if (args.length != 1) {
            throw new IllegalArgumentException("usage: ExportSidecar.java <outdir>");
        }
        List<String> lines = new ArrayList<>();
        Options info = currentProgram.getOptions(Program.PROGRAM_INFO);
        for (String name : PROGRAM_FLAGS) {
            if (info.contains(name)) {
                lines.add("PROGOPT " + info.getBoolean(name, false) + " " + name);
            }
        }
        for (Function f : currentProgram.getFunctionManager().getFunctions(true)) {
            lines.add("SIGSRC " + f.getEntryPoint() + " " + f.getSignatureSource());
            if (f.getSignatureSource() != SourceType.DEFAULT) {
                lines.add(signature(f));
            }
            if (loaderNeedsBody(f)) {
                List<String> ranges = new ArrayList<>();
                for (AddressRange r : f.getBody()) {
                    ranges.add(r.getMinAddress() + "-" + r.getMaxAddress());
                }
                lines.add("FUNCBODY " + f.getEntryPoint() + " " + f.getSymbol().getSource() + " "
                    + String.join(",", ranges) + " " + f.getName());
            }
            List<String> vars = new ArrayList<>();
            for (Variable v : f.getLocalVariables()) {
                vars.add(v.getName() + "@" + v.getVariableStorage());
            }
            Collections.sort(vars);
            lines.add("VARS " + f.getEntryPoint() + " [" + String.join(",", vars) + "]");
            if (f.getStackPurgeSize() != Function.UNKNOWN_STACK_DEPTH_CHANGE) {
                lines.add("PURGE " + f.getEntryPoint() + " " + f.getStackPurgeSize());
            }
            if (f.getCallFixup() != null) {
                lines.add("FIXUP " + f.getEntryPoint() + " " + f.getCallFixup());
            }
        }
        for (Instruction i : currentProgram.getListing().getInstructions(true)) {
            if (i.getFlowOverride() != FlowOverride.NONE) {
                lines.add("FLOW " + i.getAddress() + " " + i.getFlowOverride());
            }
        }
        ReferenceManager refs = currentProgram.getReferenceManager();
        for (Address from : refs.getReferenceSourceIterator(currentProgram.getMemory(), true)) {
            for (Reference r : refs.getReferencesFrom(from)) {
                if (r.isStackReference()) {
                    lines.add("STKREF " + r.getFromAddress() + " " + ((StackReference) r).getStackOffset() + " " + r.getReferenceType()
                        + ":" + r.getReferenceType().getValue() + " " + r.getOperandIndex() + " " + r.getSource() + " " + (r.isPrimary() ? 1 : 0));
                    continue;
                }
                if (r.isMemoryReference() && from.getAddressSpace().isOverlaySpace()) {
                    lines.add("OVREF " + r.getFromAddress() + " " + r.getToAddress() + " " + r.getReferenceType()
                        + ":" + r.getReferenceType().getValue() + " " + r.getOperandIndex() + " " + r.getSource() + " "
                        + (r.isPrimary() ? 1 : 0));
                    continue;
                }
                if (r.getSource() != SourceType.ANALYSIS || !r.isMemoryReference()) {
                    continue;
                }
                lines.add("REF " + r.getFromAddress() + " " + r.getToAddress() + " " + r.getReferenceType()
                    + ":" + r.getReferenceType().getValue() + " " + r.getOperandIndex() + " " + (r.isPrimary() ? 1 : 0));
            }
        }
        ArrayDeque<Symbol> queue = new ArrayDeque<>();
        queue.add(currentProgram.getGlobalNamespace().getSymbol());
        while (!queue.isEmpty()) {
            for (SymbolIterator it = currentProgram.getSymbolTable().getChildren(queue.poll()); it.hasNext();) {
                Symbol c = it.next();
                SymbolType t = c.getSymbolType();
                if (t == SymbolType.NAMESPACE || t == SymbolType.CLASS) {
                    lines.add("NS " + namespacePath((Namespace) c.getObject()) + " " + c.getSource());
                    queue.add(c);
                } else if (t == SymbolType.FUNCTION) {
                    queue.add(c);
                } else if (t == SymbolType.LIBRARY) {
                    throw new IllegalStateException("external libraries are not supported by the sidecar: " + c.getName(true));
                }
            }
        }
        for (Symbol s : currentProgram.getSymbolTable().getAllSymbols(true)) {
            if (s.getSource() == SourceType.DEFAULT || s.isExternal()) {
                continue;
            }
            if (s.getParentNamespace().isGlobal() && s.getSource() != SourceType.ANALYSIS) {
                continue;
            }
            lines.add("SYM " + s.getAddress() + " " + s.getSymbolType() + ":" + s.getSymbolType().getID() + " " + s.getSource() + " "
                + (s.isPrimary() ? 1 : 0) + " " + namespacePath(s.getParentNamespace()) + " :: " + s.getName()
                + " :: " + s.getParentNamespace().getName(true));
        }
        for (String tree : currentProgram.getListing().getTreeNames()) {
            treeOrder(lines, tree, currentProgram.getListing().getRootModule(tree), "");
        }
        for (MemoryBlock b : currentProgram.getMemory().getBlocks()) {
            if (!b.isOverlay()) {
                continue;
            }
            for (Address a : currentProgram.getListing().getCommentAddressIterator(
                    new ghidra.program.model.address.AddressSet(b.getStart(), b.getEnd()), true)) {
                for (CommentType type : CommentType.values()) {
                    String c = currentProgram.getListing().getComment(type, a);
                    if (c != null) {
                        lines.add("OVCMT " + a + " " + type + " " + text(c));
                    }
                }
            }
        }
        memoryLayout(lines);
        Collections.sort(lines);
        String folder = currentProgram.getDomainFile().getParent().getPathname();
        File dir = new File(args[0], folder);
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IllegalStateException("cannot create " + dir);
        }
        File out = new File(dir, currentProgram.getDomainFile().getName() + ".sidecar");
        try (PrintWriter w = new PrintWriter(out, StandardCharsets.UTF_8)) {
            w.println("# FOSSRing Ghidra sidecar v2: what the XML export leaves out (ghidra_scripts/ExportSidecar.java)");
            for (String line : lines) {
                w.println(line);
            }
        }
        println("wrote " + lines.size() + " sidecar lines -> " + out);
    }

    /** The SIGNATURE line for a function; ApplySidecar.java writes the same line to compare. */
    static String signature(Function f) {
        boolean custom = f.hasCustomVariableStorage();
        List<String> parts = new ArrayList<>();
        parts.add("SIGNATURE " + f.getEntryPoint());
        parts.add(String.valueOf(custom));
        parts.add(String.valueOf(f.hasVarArgs()));
        parts.add(text(f.getCallingConventionName()));
        parts.add(typeRef(f.getReturnType()) + " | " + (custom ? f.getReturn().getVariableStorage().getSerializationString() : "-"));
        for (ghidra.program.model.listing.Parameter p : f.getParameters()) {
            if (!custom && p.isAutoParameter()) {
                continue;
            }
            if (p.getName().contains(" | ")) {
                throw new IllegalStateException("parameter name clashes with the sidecar syntax: " + p.getName());
            }
            parts.add(text(p.getName()) + " | " + typeRef(p.getDataType()) + " | " + p.getSource() + " | "
                + (custom ? p.getVariableStorage().getSerializationString() : "-"));
        }
        return String.join(" :: ", parts);
    }

    /** <category of the base type> | <type name>, e.g. "/std | span *": unambiguous, and parseable with that category. */
    static String typeRef(ghidra.program.model.data.DataType dt) {
        ghidra.program.model.data.DataType base = dt;
        while (true) {
            if (base instanceof ghidra.program.model.data.Pointer p && p.getDataType() != null) {
                base = p.getDataType();
            } else if (base instanceof ghidra.program.model.data.Array a) {
                base = a.getDataType();
            } else {
                break;
            }
        }
        String ref = text(base.getCategoryPath().getPath()) + " | " + text(dt.getName());
        if (ref.split(" \\| ", -1).length != 2) {
            throw new IllegalStateException("data type name clashes with the sidecar syntax: " + dt.getPathName());
        }
        return ref;
    }

    static final int HEX_RUN = 64;

    /** BLOCK, FILEBYTES, FBORIG and FBRAW lines. */
    private void memoryLayout(List<String> lines) throws Exception {
        Memory memory = currentProgram.getMemory();
        List<FileBytes> files = memory.getAllFileBytes();
        // Which bytes of each file bytes some block shows; the XML carries those.
        List<boolean[]> shown = new ArrayList<>();
        for (FileBytes fb : files) {
            if (fb.getSize() > Integer.MAX_VALUE) {
                throw new IllegalStateException("file bytes too large for the sidecar: " + fb.getFilename());
            }
            shown.add(new boolean[(int) fb.getSize()]);
        }
        for (MemoryBlock b : memory.getBlocks()) {
            Address start = b.getStart();
            List<String> pieces = new ArrayList<>();
            for (MemoryBlockSourceInfo i : b.getSourceInfos()) {
                long offset = i.getMinAddress().subtract(start);
                String kind;
                if (i.getFileBytes().isPresent()) {
                    FileBytes fb = i.getFileBytes().get();
                    int id = files.indexOf(fb);
                    long from = i.getFileBytesOffset();
                    Arrays.fill(shown.get(id), (int) from, (int) (from + i.getLength()), true);
                    kind = "file:" + id + ":0x" + Long.toHexString(from);
                } else if (i.getMappedRange().isPresent()) {
                    String source = i.getMappedRange().get().getMinAddress().toString(true);
                    if (b.getType() == MemoryBlockType.BIT_MAPPED) {
                        kind = "bitmapped:" + source;
                    } else {
                        ByteMappingScheme s = i.getByteMappingScheme().orElse(new ByteMappingScheme(1, 1));
                        kind = "mapped:" + source + ":" + s.getMappedByteCount() + ":" + s.getMappedSourceByteCount();
                    }
                } else {
                    kind = b.isInitialized() ? "init" : "uninit";
                }
                pieces.add("0x" + Long.toHexString(offset) + "+0x" + Long.toHexString(i.getLength()) + "=" + kind);
            }
            AddressSpace space = start.getAddressSpace();
            String overlay = null;
            Address base = start;
            if (space instanceof OverlayAddressSpace) {
                overlay = space.getName();
                base = ((OverlayAddressSpace) space).getOverlayedSpace().getAddress(start.getOffset());
            }
            lines.add("BLOCK " + base.toString(true) + " 0x" + Long.toHexString(b.getSize()) + " "
                + (b.isRead() ? "r" : "-") + (b.isWrite() ? "w" : "-") + (b.isExecute() ? "x" : "-") + " "
                + b.isVolatile() + " " + b.isArtificial() + " " + String.join(",", pieces)
                + " :: " + text(b.getName()) + " :: " + text(overlay) + " :: " + text(b.getSourceName())
                + " :: " + text(b.getComment()));
        }
        for (int id = 0; id < files.size(); id++) {
            FileBytes fb = files.get(id);
            int size = (int) fb.getSize();
            byte[] original = new byte[size];
            byte[] modified = new byte[size];
            if (fb.getOriginalBytes(0, original) != size || fb.getModifiedBytes(0, modified) != size) {
                throw new IllegalStateException("cannot read the file bytes of " + fb.getFilename());
            }
            StringBuilder sha = new StringBuilder();
            for (byte x : MessageDigest.getInstance("SHA-256").digest(original)) {
                sha.append(String.format("%02x", x));
            }
            lines.add("FILEBYTES " + id + " 0x" + Long.toHexString(fb.getFileOffset()) + " 0x" + Long.toHexString(size)
                + " " + sha + " :: " + text(fb.getFilename()));
            boolean[] s = shown.get(id);
            int i = 0;
            while (i < size) {
                // Shown and unchanged bytes come from the XML; anything else is written here.
                boolean raw = !s[i];
                if (!raw && original[i] == modified[i]) {
                    i++;
                    continue;
                }
                int j = i;
                while (j < size && j - i < HEX_RUN && !s[j] == raw && (raw || original[j] != modified[j])) {
                    j++;
                }
                lines.add((raw ? "FBRAW " : "FBORIG ") + id + " 0x" + Long.toHexString(i) + " " + hex(original, i, j));
                i = j;
            }
        }
    }

    private static String hex(byte[] b, int from, int to) {
        StringBuilder s = new StringBuilder();
        for (int i = from; i < to; i++) {
            s.append(String.format("%02x", b[i]));
        }
        return s.toString();
    }

    /** A text field: \N for none; backslashes and line breaks escaped; no " :: ". */
    static String text(String s) {
        if (s == null) {
            return "\\N";
        }
        String e = s.replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "\\r");
        if (e.contains(" :: ") || e.startsWith(":: ") || e.endsWith(" ::") || e.equals("\\N")) {
            throw new IllegalStateException("text clashes with the sidecar syntax: " + s);
        }
        return e;
    }

    private static void treeOrder(List<String> lines, String tree, ProgramModule module, String path) {
        List<String> names = new ArrayList<>();
        for (Group g : module.getChildren()) {
            if (g.getName().contains(" :: ") || g.getName().contains("/") || tree.contains(" :: ")) {
                throw new IllegalStateException("program tree name clashes with the sidecar syntax: " + tree + " " + g.getName());
            }
            names.add(g.getName());
        }
        lines.add("TREE " + tree + " :: " + path + " :: " + String.join(" :: ", names));
        for (Group g : module.getChildren()) {
            if (g instanceof ProgramModule) {
                treeOrder(lines, tree, (ProgramModule) g, path.isEmpty() ? g.getName() : path + "/" + g.getName());
            }
        }
    }

    private static String namespacePath(Namespace ns) {
        if (ns.isGlobal()) {
            return "Global";
        }
        List<String> parts = new ArrayList<>();
        for (Namespace n = ns; !n.isGlobal(); n = n.getParentNamespace()) {
            SymbolType t = n.getSymbol().getSymbolType();
            if (n instanceof Function) {
                parts.add(0, "@" + ((Function) n).getEntryPoint());
            } else if (t == SymbolType.CLASS) {
                parts.add(0, "class:" + n.getName());
            } else if (t == SymbolType.NAMESPACE) {
                if (n.getName().equals("Global") || n.getName().startsWith("@") || n.getName().startsWith("class:")) {
                    throw new IllegalStateException("namespace name clashes with the sidecar path syntax: " + n.getName(true));
                }
                parts.add(0, n.getName());
            } else {
                throw new IllegalStateException("unsupported namespace kind " + t + " for " + n.getName(true));
            }
        }
        return String.join("::", parts);
    }
}
