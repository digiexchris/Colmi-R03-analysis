// Test fixture for ghidra-project.bats: gives the smoke firmware one of each thing
// Ghidra's XML export leaves out and the sidecar must carry: a flow override, a
// call fixup, an analysis reference and an analysis stack reference, a function
// with a default name that owns a jump-table override namespace (the case that
// can't be looked up by name), an empty namespace, a namespace created by
// analysis holding a function, a program tree in a non-default order, and a
// patched byte in a block loaded from the file (AnnotateSmoke made a
// byte-mapped block), and a function that starts with a jump into its own loop.
// First it clears the one signature the demangler made (smoke::sum), which the
// XML export can't carry; the firmware programs have none, and the export warns
// about them.
//@category FOSSRing.Tests

import ghidra.app.script.GhidraScript;
import ghidra.program.model.mem.MemoryBlock;
import ghidra.program.model.address.Address;
import ghidra.program.model.address.AddressSet;
import ghidra.program.model.listing.FlowOverride;
import ghidra.program.model.data.Undefined;
import ghidra.program.model.listing.Function;
import ghidra.program.model.listing.Function.FunctionUpdateType;
import ghidra.program.model.listing.Instruction;
import ghidra.program.model.listing.ProgramModule;
import ghidra.program.model.symbol.Namespace;
import ghidra.program.model.symbol.RefType;
import ghidra.program.model.symbol.SourceType;
import ghidra.program.model.symbol.SymbolTable;
import ghidra.program.model.symbol.SymbolUtilities;
import java.math.BigInteger;
import java.util.List;

public class SidecarSmoke extends GhidraScript {
    @Override
    public void run() throws Exception {
        Function main = getGlobalFunctions("SMOKE_RunApplication").get(0);
        for (Function f : currentProgram.getFunctionManager().getFunctions(true)) {
            if (f.getSignatureSource() == SourceType.ANALYSIS) {
                f.setCallingConvention(Function.UNKNOWN_CALLING_CONVENTION_STRING);
                f.replaceParameters(List.of(), FunctionUpdateType.DYNAMIC_STORAGE_ALL_PARAMS, true, SourceType.DEFAULT);
                f.setReturnType(Undefined.getUndefinedDataType(1), SourceType.DEFAULT);
                f.setSignatureSource(SourceType.DEFAULT);
            }
        }
        // A call inside main: its flow becomes CALL_RETURN, and its callee gets a call fixup.
        Instruction call = null;
        for (Instruction i : currentProgram.getListing().getInstructions(main.getBody(), true)) {
            if (i.getFlowType().isCall() && i.getFlows().length == 1 && getFunctionAt(i.getFlows()[0]) != null) {
                call = i;
                break;
            }
        }
        if (call == null) {
            throw new IllegalStateException("no direct call in SMOKE_RunApplication");
        }
        call.setFlowOverride(FlowOverride.CALL_RETURN);
        Function callee = getFunctionAt(call.getFlows()[0]);
        callee.setCallFixup("switch8_r3");
        // Analysis references, memory and stack, on the instruction after the call.
        Instruction next = call.getNext();
        currentProgram.getReferenceManager().addMemoryReference(next.getAddress(), main.getEntryPoint(),
            RefType.DATA, SourceType.ANALYSIS, 0);
        currentProgram.getReferenceManager().addStackReference(next.getAddress(), 0, -0x40, RefType.READ, SourceType.ANALYSIS);
        // Another function loses its name, so it's FUN_<entry>, and owns an override namespace.
        Function plain = null;
        for (Function f : currentProgram.getFunctionManager().getFunctions(true)) {
            if (f != main && f != callee && !f.isThunk() && f.getBody().getNumAddresses() >= 8) {
                plain = f;
                break;
            }
        }
        if (plain == null) {
            throw new IllegalStateException("no third function of 8 bytes or more");
        }
        plain.setName(SymbolUtilities.getDefaultFunctionName(plain.getEntryPoint()), SourceType.DEFAULT);
        SymbolTable st = currentProgram.getSymbolTable();
        Namespace override = st.createNameSpace(plain, "override", SourceType.USER_DEFINED);
        Namespace jmp = st.createNameSpace(override, "jmp_" + plain.getEntryPoint(), SourceType.USER_DEFINED);
        Address inside = plain.getEntryPoint().add(4);
        st.createLabel(inside, "switch", jmp, SourceType.USER_DEFINED);
        st.createLabel(inside, "case_1", jmp, SourceType.USER_DEFINED);
        st.createNameSpace(null, "EmptyNamespace", SourceType.USER_DEFINED);
        Namespace sw = st.createNameSpace(null, "switchD_" + callee.getEntryPoint(), SourceType.ANALYSIS);
        callee.setParentNamespace(sw);
        // The last top-level fragment of the program tree moves to the front.
        ProgramModule root = currentProgram.getListing().getDefaultRootModule();
        root.moveChild(root.getChildren()[root.getNumChildren() - 1].getName(), 0);
        // One patched byte in a block loaded from the file: the program keeps the
        // file's original byte as well, which the XML can't carry.
        Address patch = null;
        for (MemoryBlock b : currentProgram.getMemory().getBlocks()) {
            if (!b.isLoaded() || !b.isInitialized() || b.getSourceInfos().get(0).getFileBytes().isEmpty()) {
                continue;
            }
            for (Address a = b.getEnd(); a != null && a.compareTo(b.getStart()) >= 0; a = a.previous()) {
                if (currentProgram.getListing().getUndefinedDataAt(a) != null
                        && !currentProgram.getReferenceManager().hasReferencesTo(a)) {
                    patch = a;
                    break;
                }
            }
            if (patch != null) {
                break;
            }
        }
        if (patch == null) {
            throw new IllegalStateException("no undefined byte in a block loaded from the file");
        }
        currentProgram.getMemory().setByte(patch, (byte) ~currentProgram.getMemory().getByte(patch));
        // A loop the compiler entered at its test: b.n to the test; subs; cmp; bne; bx lr.
        // The XML loader takes such a function for a thunk of its second half.
        Address loop = toAddr(0x30000000L);
        createMemoryBlock("LOOPCODE", loop, new byte[] {0x00, (byte) 0xe0, 0x01, 0x38, 0x00, 0x28,
            (byte) 0xfc, (byte) 0xd1, 0x70, 0x47}, false).setExecute(true);
        currentProgram.getProgramContext().setValue(currentProgram.getRegister("TMode"), loop, loop.add(9), BigInteger.ONE);
        disassemble(loop);
        currentProgram.getFunctionManager().createFunction("SMOKE_CountDown", loop,
            new AddressSet(loop, loop.add(9)), SourceType.USER_DEFINED);
        println("SidecarSmoke: call at " + call.getAddress() + ", fixup on " + callee.getName(true)
            + ", default-named " + plain.getName() + ", patched byte at " + patch);
    }
}
