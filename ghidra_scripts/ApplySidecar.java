// Applies a sidecar written by ExportSidecar.java to a program just imported
// from its XML export, so the rebuilt program matches the original. Order
// matters: signature sources, then flow overrides (which change an
// instruction's own references), then analysis references, then namespaces,
// then symbols; last, namespaces the XML loader made that the original didn't
// have are deleted.
// With "merge", it repairs a program that was rebuilt from an export without a
// sidecar and annotated since, from a sidecar of the program before that
// rebuild: it restores what the rebuild lost but never overrides later work.
// It changes signatures and namespaces only where the XML loader made them
// (source IMPORTED), restores the source of a symbol only if its name is
// unchanged, never renames a function, keeps user-set primary symbols, removes
// only local variables that analysis made, and deletes only empty namespaces the
// loader made.
// Run by tools/ghidra-project rebuild.
// Headless: -postScript ApplySidecar.java <file.sidecar> [merge]
//@category FOSSRing
import ghidra.app.script.GhidraScript;
import ghidra.program.model.listing.CommentType;
import ghidra.program.model.mem.MemoryBlock;
import ghidra.program.model.listing.Function.FunctionUpdateType;
import ghidra.program.model.listing.VariableStorage;
import ghidra.program.model.listing.ParameterImpl;
import ghidra.program.model.listing.ReturnParameterImpl;
import ghidra.util.data.DataTypeParser;
import ghidra.program.model.data.DataTypeManager;
import ghidra.program.model.data.DataType;
import ghidra.program.model.data.CategoryPath;
import ghidra.app.util.NamespaceUtils;
import ghidra.program.model.address.Address;
import ghidra.program.model.address.AddressSet;
import ghidra.program.model.listing.FlowOverride;
import ghidra.framework.options.Options;
import ghidra.program.model.listing.Function;
import ghidra.program.model.listing.Group;
import ghidra.program.model.listing.ProgramModule;
import ghidra.program.model.listing.Program;
import ghidra.program.model.listing.Instruction;
import ghidra.program.model.listing.Variable;
import ghidra.program.model.symbol.Namespace;
import ghidra.program.model.symbol.RefType;
import ghidra.program.model.symbol.RefTypeFactory;
import ghidra.program.model.symbol.Reference;
import ghidra.program.model.symbol.ReferenceManager;
import ghidra.program.model.symbol.SourceType;
import ghidra.program.model.symbol.StackReference;
import ghidra.program.model.symbol.Symbol;
import ghidra.program.model.symbol.SymbolIterator;
import ghidra.program.model.symbol.SymbolTable;
import ghidra.program.model.symbol.SymbolType;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.List;

public class ApplySidecar extends GhidraScript {
    private Address addr(String s) {
        Address a = currentProgram.getAddressFactory().getAddress(s);
        if (a == null) {
            throw new IllegalArgumentException("bad address " + s);
        }
        return a;
    }

    /** A data type from ExportSidecar.typeRef's category and name. */
    private static DataType type(DataTypeParser parser, String category, String name) throws Exception {
        DataType dt = parser.parse(RebuildProgram.text(name), new CategoryPath(RebuildProgram.text(category)));
        if (dt == null) {
            throw new IllegalStateException("no data type " + name + " in " + category);
        }
        return dt;
    }

    @Override
    public void run() throws Exception {
        String[] args = getScriptArgs();
        if (args.length < 1 || args.length > 2 || (args.length == 2 && !args[1].equals("merge"))) {
            throw new IllegalArgumentException("usage: ApplySidecar.java <file.sidecar> [merge]");
        }
        boolean merge = args.length == 2;
        List<String[]> fixup = new ArrayList<>();
        List<String[]> sig = new ArrayList<>(), flow = new ArrayList<>(), ref = new ArrayList<>(), sym = new ArrayList<>(),
            nsLines = new ArrayList<>(), purge = new ArrayList<>(), funcbody = new ArrayList<>(), tree = new ArrayList<>(), progopt = new ArrayList<>(), stkref = new ArrayList<>(), vars = new ArrayList<>(), ovref = new ArrayList<>(),
            ovcmt = new ArrayList<>();
        List<String> signature = new ArrayList<>();
        for (String line : Files.readAllLines(Path.of(args[0]), StandardCharsets.UTF_8)) {
            if (line.isBlank() || line.startsWith("#")) {
                continue;
            }
            String[] f = line.split(" ");
            switch (f[0]) {
                case "SIGSRC" -> sig.add(f);
                case "FUNCBODY" -> funcbody.add(line.split(" ", 5));
                case "FIXUP" -> fixup.add(f);
                case "PURGE" -> purge.add(f);
                case "FLOW" -> flow.add(f);
                case "REF" -> ref.add(f);
                case "SYM" -> sym.add(line.split(" ", 6));
                case "NS" -> nsLines.add(f);
                case "STKREF" -> stkref.add(f);
                case "PROGOPT" -> progopt.add(line.split(" ", 3));
                case "TREE" -> tree.add(line.substring(5).split(" :: ", -1));
                case "VARS" -> vars.add(line.split(" ", 3));
                case "SIGNATURE" -> signature.add(line);
                case "OVREF" -> ovref.add(f);
                case "OVCMT" -> ovcmt.add(line.split(" ", 4));
                // The memory layout, which RebuildProgram.java builds before the XML is loaded.
                case "BLOCK", "FILEBYTES", "FBORIG", "FBRAW" -> { }
                default -> throw new IllegalArgumentException("unknown sidecar line: " + line);
            }
        }
        // Functions the XML loader made up: a function that starts with a jump
        // becomes a thunk of a second one at the jump's target.
        if (!merge) {
            Set<Address> listed = new HashSet<>();
            for (String[] f : sig) {
                listed.add(addr(f[1]));
            }
            List<Address> extra = new ArrayList<>();
            for (Function fn : currentProgram.getFunctionManager().getFunctions(true)) {
                if (!listed.contains(fn.getEntryPoint())) {
                    extra.add(fn.getEntryPoint());
                }
            }
            for (String[] f : funcbody) {
                Function fn = getFunctionAt(addr(f[1]));
                if (fn != null && fn.isThunk()) {
                    fn.setThunkedFunction(null);
                }
            }
            for (Address a : extra) {
                removeFunctionAt(a);
            }
        }
        // Functions the XML loader couldn't create (an entry that isn't an
        // instruction, inside data the loader made first) or gave a wrong body.
        int created = 0;
        for (String[] f : funcbody) {
            Address entry = addr(f[1]);
            Function present = getFunctionAt(entry);
            if (present != null && merge) {
                continue;
            }
            AddressSet body = new AddressSet();
            for (String range : f[3].split(",")) {
                String[] ends = range.split("-");
                body.add(addr(ends[0]), addr(ends[1]));
            }
            if (present != null) {
                if (!present.getBody().equals(body)) {
                    present.setBody(body);
                }
                continue;
            }
            SourceType src = SourceType.valueOf(f[2]);
            currentProgram.getFunctionManager().createFunction(src == SourceType.DEFAULT ? null : f[4], entry, body, src);
            created++;
        }
        // Stored signatures, exactly: the XML keeps them only as C text, which
        // can fail to parse back. A merge keeps the project's own.
        int signatures = 0;
        if (!merge) {
            DataTypeManager dtm = currentProgram.getDataTypeManager();
            DataTypeParser parser = new DataTypeParser(dtm, dtm, null, DataTypeParser.AllowedDataTypes.ALL);
            for (String line : signature) {
                String[] p = line.split(" :: ", -1);
                Function fn = getFunctionAt(addr(p[0].substring("SIGNATURE ".length())));
                if (fn == null) {
                    throw new IllegalStateException("SIGNATURE: no function at " + p[0]);
                }
                if (ExportSidecar.signature(fn).equals(line)) {
                    continue;
                }
                boolean custom = Boolean.parseBoolean(p[1]);
                String[] ret = p[4].split(" \\| ", -1);
                DataType rt = type(parser, ret[0], ret[1]);
                ReturnParameterImpl rp = custom
                    ? new ReturnParameterImpl(rt, VariableStorage.deserialize(currentProgram, ret[2]), currentProgram)
                    : new ReturnParameterImpl(rt, currentProgram);
                List<Variable> params = new ArrayList<>();
                for (int i = 5; i < p.length; i++) {
                    String[] q = p[i].split(" \\| ", -1);
                    SourceType ps = SourceType.valueOf(q[3]);
                    String name = ps == SourceType.DEFAULT ? null : RebuildProgram.text(q[0]);
                    DataType dt = type(parser, q[1], q[2]);
                    params.add(custom
                        ? new ParameterImpl(name, dt, VariableStorage.deserialize(currentProgram, q[4]), currentProgram, ps)
                        : new ParameterImpl(name, dt, currentProgram, ps));
                }
                fn.updateFunction(RebuildProgram.text(p[3]), rp, params,
                    custom ? FunctionUpdateType.CUSTOM_STORAGE : FunctionUpdateType.DYNAMIC_STORAGE_FORMAL_PARAMS,
                    true, fn.getSignatureSource() == SourceType.DEFAULT ? SourceType.IMPORTED : fn.getSignatureSource());
                fn.setVarArgs(Boolean.parseBoolean(p[2]));
                String got = ExportSidecar.signature(fn);
                if (!got.equals(line)) {
                    throw new IllegalStateException("can't reproduce a signature:\n  want " + line + "\n  got  " + got);
                }
                signatures++;
            }
        }
        for (String[] f : sig) {
            Function fn = getFunctionAt(addr(f[1]));
            if (fn == null) {
                throw new IllegalStateException("SIGSRC: no function at " + f[1]);
            }
            SourceType src = SourceType.valueOf(f[2]);
            if (fn.getSignatureSource() != src && (!merge || fn.getSignatureSource() == SourceType.IMPORTED)) {
                if (src == SourceType.DEFAULT) {
                    fn.setCustomVariableStorage(false);
                }
                fn.setSignatureSource(src);
            }
        }
        // Stack purge: as listed, unknown for every other function.
        Map<Address, Integer> purges = new HashMap<>();
        for (String[] f : purge) {
            purges.put(addr(f[1]), Integer.parseInt(f[2]));
        }
        for (Function fn : currentProgram.getFunctionManager().getFunctions(true)) {
            int want = purges.getOrDefault(fn.getEntryPoint(), Function.UNKNOWN_STACK_DEPTH_CHANGE);
            if (fn.getStackPurgeSize() != want) {
                fn.setStackPurgeSize(want);
            }
        }
        for (String[] f : fixup) {
            Function fn = getFunctionAt(addr(f[1]));
            if (fn == null) {
                throw new IllegalStateException("FIXUP: no function at " + f[1]);
            }
            fn.setCallFixup(f[2]);
        }
        for (String[] f : flow) {
            Instruction i = getInstructionAt(addr(f[1]));
            if (i == null) {
                throw new IllegalStateException("FLOW: no instruction at " + f[1]);
            }
            i.setFlowOverride(FlowOverride.valueOf(f[2]));
        }
        ReferenceManager refs = currentProgram.getReferenceManager();
        for (String[] f : ref) {
            Address from = addr(f[1]), to = addr(f[2]);
            int op = Integer.parseInt(f[4]);
            RefType type = RefTypeFactory.get(Byte.parseByte(f[3].substring(f[3].indexOf(':') + 1)));
            Reference r = refs.getReference(from, to, op);
            if (r == null) {
                r = refs.addMemoryReference(from, to, type, SourceType.ANALYSIS, op);
            } else if (r.getReferenceType() != type) {
                r = refs.updateRefType(r, type);
            }
            if (f[5].equals("1") && !r.isPrimary()) {
                refs.setPrimary(r, true);
            }
        }
        // References from overlay blocks and comments in them, exactly: the XML
        // export leaves them out.
        Map<String, String[]> ovWanted = new HashMap<>();
        for (String[] f : ovref) {
            ovWanted.put(f[1] + " " + f[2] + " " + f[4], f);
        }
        int overlayRefs = 0;
        for (MemoryBlock b : currentProgram.getMemory().getBlocks()) {
            if (!b.isOverlay()) {
                continue;
            }
            for (Address from : refs.getReferenceSourceIterator(new AddressSet(b.getStart(), b.getEnd()), true)) {
                for (Reference r : refs.getReferencesFrom(from)) {
                    if (r.isMemoryReference() && !ovWanted.containsKey(from + " " + r.getToAddress() + " " + r.getOperandIndex())) {
                        refs.delete(r);
                    }
                }
            }
        }
        for (String[] f : ovref) {
            Address from = addr(f[1]), to = addr(f[2]);
            int op = Integer.parseInt(f[4]);
            RefType type = RefTypeFactory.get(Byte.parseByte(f[3].substring(f[3].indexOf(':') + 1)));
            SourceType src = SourceType.valueOf(f[5]);
            Reference r = refs.getReference(from, to, op);
            if (r != null && (r.getReferenceType() != type || r.getSource() != src)) {
                refs.delete(r);
                r = null;
            }
            if (r == null) {
                r = refs.addMemoryReference(from, to, type, src, op);
                overlayRefs++;
            }
            if (f[6].equals("1") != r.isPrimary()) {
                refs.setPrimary(r, f[6].equals("1"));
            }
        }
        Map<String, String> cmtWanted = new HashMap<>();
        for (String[] f : ovcmt) {
            cmtWanted.put(addr(f[1]) + " " + f[2], RebuildProgram.text(f.length > 3 ? f[3] : ""));
        }
        int overlayComments = 0;
        Set<Address> commented = new HashSet<>();
        for (String[] f : ovcmt) {
            commented.add(addr(f[1]));
        }
        for (MemoryBlock b : currentProgram.getMemory().getBlocks()) {
            if (b.isOverlay()) {
                for (Address a : currentProgram.getListing().getCommentAddressIterator(new AddressSet(b.getStart(), b.getEnd()), true)) {
                    commented.add(a);
                }
            }
        }
        for (Address a : commented) {
            {
                for (CommentType type : CommentType.values()) {
                    String want = cmtWanted.get(a + " " + type);
                    if (!java.util.Objects.equals(currentProgram.getListing().getComment(type, a), want)) {
                        currentProgram.getListing().setComment(a, type, want);
                        overlayComments++;
                    }
                }
            }
        }
        // Stack references: exactly the original's set. The XML loader reruns
        // stack analysis, which leaves some out and adds others.
        Map<String, String[]> stkWanted = new HashMap<>();
        for (String[] f : stkref) {
            stkWanted.put(f[1] + " " + f[4] + " " + f[2], f);
        }
        List<Reference> stkExtra = new ArrayList<>();
        Set<String> stkHave = new HashSet<>();
        for (Address from : refs.getReferenceSourceIterator(currentProgram.getMemory(), true)) {
            for (Reference r : refs.getReferencesFrom(from)) {
                if (!r.isStackReference()) {
                    continue;
                }
                String key = from + " " + r.getOperandIndex() + " " + ((StackReference) r).getStackOffset();
                String[] f = stkWanted.get(key);
                if (f == null || !SourceType.valueOf(f[5]).equals(r.getSource())
                        || r.getReferenceType().getValue() != Byte.parseByte(f[3].substring(f[3].indexOf(':') + 1))) {
                    stkExtra.add(r);
                } else {
                    stkHave.add(key);
                }
            }
        }
        for (Reference r : stkExtra) {
            refs.delete(r);
        }
        for (Map.Entry<String, String[]> e : stkWanted.entrySet()) {
            String[] f = e.getValue();
            Reference r;
            if (stkHave.contains(e.getKey())) {
                r = null;
                for (Reference c : refs.getReferencesFrom(addr(f[1]), Integer.parseInt(f[4]))) {
                    if (c.isStackReference() && ((StackReference) c).getStackOffset() == Integer.parseInt(f[2])) {
                        r = c;
                    }
                }
            } else {
                r = refs.addStackReference(addr(f[1]), Integer.parseInt(f[4]), Integer.parseInt(f[2]),
                    RefTypeFactory.get(Byte.parseByte(f[3].substring(f[3].indexOf(':') + 1))), SourceType.valueOf(f[5]));
            }
            if (f[6].equals("1") && !r.isPrimary()) {
                refs.setPrimary(r, true);
            }
        }
        // Local variables: remove ones the original didn't have; a missing one means
        // the XML didn't carry it, which this can't repair.
        int varsRemoved = 0;
        for (String[] f : vars) {
            Function fn = getFunctionAt(addr(f[1]));
            if (fn == null) {
                throw new IllegalStateException("VARS: no function at " + f[1]);
            }
            String list = f[2].substring(1, f[2].length() - 1);
            Set<String> want = new HashSet<>(list.isEmpty() ? List.of() : List.of(list.split(",")));
            Set<String> have = new HashSet<>();
            for (Variable v : fn.getLocalVariables()) {
                String key = v.getName() + "@" + v.getVariableStorage();
                if (want.contains(key)) {
                    have.add(key);
                } else if (!merge || v.getSource() != SourceType.USER_DEFINED) {
                    fn.removeVariable(v);
                    varsRemoved++;
                }
            }
            if (!have.containsAll(want)) {
                want.removeAll(have);
                if (!merge) {
                    throw new IllegalStateException("VARS: " + fn.getName() + " lacks " + want);
                }
                // Renamed since, or lost and not repairable from here.
                println("VARS: " + fn.getName() + " lacks " + want);
            }
        }
        SymbolTable st = currentProgram.getSymbolTable();
        Set<String> wanted = new HashSet<>();
        // Path texts of the lookalike namespaces the XML loader makes for a
        // function it can't find by name, with every enclosing path.
        Set<String> lookalikes = new HashSet<>();
        for (String[] f : sym) {
            String[] parts = f[5].split(" :: ", 3);
            if (parts.length == 3 && parts[0].contains("@")) {
                String text = parts[2];
                for (int i = text.indexOf("::"); i >= 0; i = text.indexOf("::", i + 2)) {
                    lookalikes.add(text.substring(0, i));
                }
                lookalikes.add(text);
            }
        }
        for (String[] f : nsLines) {
            Symbol s = namespace(st, f[1]).getSymbol();
            SourceType src = SourceType.valueOf(f[2]);
            if (s.getSource() != src && (!merge || s.getSource() == SourceType.IMPORTED)) {
                s.setSource(src);
            }
            wanted.add(f[1]);
        }
        for (String[] f : sym) {
            Address a = addr(f[1]);
            SymbolType type = SymbolType.getSymbolType(Integer.parseInt(f[2].substring(f[2].indexOf(':') + 1)));
            SourceType src = SourceType.valueOf(f[3]);
            String[] parts = f[5].split(" :: ", 3);
            String nsPath = parts[0], name = parts[1];
            Namespace ns = namespace(st, nsPath);
            String nsText = parts.length == 3 ? parts[2] : ns.getName(true);
            // Prefer the symbol already in its namespace; otherwise take the one
            // the XML loader made under the same name, which it puts either in the
            // global namespace or in a lookalike plain namespace named by the path
            // text the XML had (it can't find a function by a default name, or by
            // a name it has had since); otherwise the
            // function's own symbol; otherwise create it. Several labels can share
            // a name and an address in different namespaces (switch cases).
            Symbol s = null;
            for (Symbol c : st.getSymbols(a)) {
                if (c.getName().equals(name) && c.getParentNamespace().equals(ns)) {
                    s = c;
                }
            }
            if (s == null) {
                for (Symbol c : st.getSymbols(a)) {
                    if (c.getName().equals(name) && c.getSymbolType() == type && (c.getParentNamespace().isGlobal()
                            || c.getParentNamespace().getName(true).equals(nsText))) {
                        s = c;
                    }
                }
            }
            if (s == null && type == SymbolType.FUNCTION) {
                s = getFunctionAt(a).getSymbol();
                if (!s.getName().equals(name) && !merge) {
                    s.setName(name, src);
                }
            }
            if (s == null) {
                s = st.createLabel(a, name, ns, src);
            }
            if (!s.getParentNamespace().equals(ns)) {
                s.setNamespace(ns);
            }
            // A symbol matched by name hasn't been renamed since, so its source can
            // go back too; the loader marks some of them user-defined.
            if (s.getSource() != src && (!merge || s.getName().equals(name))) {
                s.setSource(src);
            }
            Symbol primary = st.getPrimarySymbol(a);
            if (f[4].equals("1") && !s.isPrimary()
                    && (!merge || primary == null || primary.getSource() != SourceType.USER_DEFINED)) {
                s.setPrimary();
            }
        }
        for (String[] f : tree) {
            ProgramModule module = currentProgram.getListing().getRootModule(f[0]);
            if (module == null) {
                throw new IllegalStateException("TREE: no program tree " + f[0]);
            }
            if (!f[1].isEmpty()) {
                for (String name : f[1].split("/")) {
                    Group g = null;
                    for (Group c : module.getChildren()) {
                        if (c.getName().equals(name)) {
                            g = c;
                        }
                    }
                    if (!(g instanceof ProgramModule)) {
                        throw new IllegalStateException("TREE: no module " + f[1] + " in " + f[0]);
                    }
                    module = (ProgramModule) g;
                }
            }
            int count = f.length == 3 && f[2].isEmpty() ? 0 : f.length - 2;
            if (merge && module.getNumChildren() != count) {
                println("TREE: " + f[0] + " " + f[1] + " has changed since; its order is left alone");
                continue;
            }
            if (module.getNumChildren() != count) {
                throw new IllegalStateException("TREE: " + f[0] + " " + f[1] + " has " + module.getNumChildren()
                    + " children, the original had " + count);
            }
            for (int i = 0; i < count; i++) {
                module.moveChild(f[i + 2], i);
            }
        }
        Options info = currentProgram.getOptions(Program.PROGRAM_INFO);
        for (String[] f : progopt) {
            info.setBoolean(f[2], Boolean.parseBoolean(f[1]));
        }
        // Delete namespaces the original didn't have, deepest first; each must be empty by now.
        List<Symbol> extra = new ArrayList<>();
        ArrayDeque<Symbol> queue = new ArrayDeque<>();
        queue.add(currentProgram.getGlobalNamespace().getSymbol());
        while (!queue.isEmpty()) {
            for (SymbolIterator it = st.getChildren(queue.poll()); it.hasNext();) {
                Symbol c = it.next();
                SymbolType t = c.getSymbolType();
                if (t == SymbolType.NAMESPACE || t == SymbolType.CLASS || t == SymbolType.FUNCTION) {
                    queue.add(c);
                }
                if ((t == SymbolType.NAMESPACE || t == SymbolType.CLASS) && !wanted.contains(namespacePath((Namespace) c.getObject()))
                        && (!merge || c.getSource() == SourceType.IMPORTED || lookalikes.contains(c.getName(true)))) {
                    extra.add(c);
                }
            }
        }
        Collections.reverse(extra);
        int deleted = 0;
        for (Symbol s : extra) {
            if (st.getChildren(s).hasNext()) {
                if (merge) {
                    println("kept namespace " + s.getName(true) + ": not in the sidecar, but holds symbols");
                    continue;
                }
                throw new IllegalStateException("namespace " + s.getName(true) + " is not in the sidecar but is not empty");
            }
            s.delete();
            deleted++;
        }
        println("applied sidecar: " + created + " functions created, " + signatures + " signatures, " + sig.size() + " signature sources, " + fixup.size() + " call fixups, " + flow.size() + " flow overrides, "
            + ref.size() + " references, " + stkref.size() + " stack references (" + stkExtra.size() + " replaced), "
            + varsRemoved + " invented local variables removed, " + nsLines.size() + " namespaces, " + sym.size() + " symbols; deleted "
            + deleted + " namespaces the original didn't have; " + overlayRefs + " overlay references and " + overlayComments
            + " overlay comments set");
    }

    // The same path syntax as ExportSidecar.java.
    private static String namespacePath(Namespace ns) {
        if (ns.isGlobal()) {
            return "Global";
        }
        List<String> parts = new ArrayList<>();
        for (Namespace n = ns; !n.isGlobal(); n = n.getParentNamespace()) {
            if (n instanceof Function) {
                parts.add(0, "@" + ((Function) n).getEntryPoint());
            } else if (n.getSymbol().getSymbolType() == SymbolType.CLASS) {
                parts.add(0, "class:" + n.getName());
            } else {
                parts.add(0, n.getName());
            }
        }
        return String.join("::", parts);
    }

    // Resolves a namespace path written by ExportSidecar.java, creating plain
    // namespaces and classes that don't exist yet. A function is named by its
    // entry address (@<entry>) and must already exist.
    private Namespace namespace(SymbolTable st, String path) throws Exception {
        Namespace ns = currentProgram.getGlobalNamespace();
        if (path.equals("Global")) {
            return ns;
        }
        for (String part : path.split("::")) {
            if (part.startsWith("@")) {
                Function f = getFunctionAt(addr(part.substring(1)));
                if (f == null) {
                    throw new IllegalStateException("no function at " + part.substring(1) + " for namespace " + path);
                }
                ns = f;
            } else if (part.startsWith("class:")) {
                String name = part.substring(6);
                Namespace c = st.getNamespace(name, ns);
                if (c != null && c.getSymbol().getSymbolType() == SymbolType.NAMESPACE) {
                    // The XML loader can't make classes, so it made a plain
                    // namespace; turn it into the class, keeping its contents.
                    c = NamespaceUtils.convertNamespaceToClass(c);
                }
                ns = c != null ? c : st.createClass(ns, name, SourceType.IMPORTED);
            } else {
                Namespace c = st.getNamespace(part, ns);
                if (c != null && c.getSymbol().getSymbolType() != SymbolType.NAMESPACE) {
                    throw new IllegalStateException(part + " in " + path + " is a " + c.getSymbol().getSymbolType()
                        + ", not a plain namespace");
                }
                ns = c != null ? c : st.createNameSpace(ns, part, SourceType.IMPORTED);
            }
        }
        return ns;
    }
}
