// ke_msg_send (ROM) returns, but Ghidra's "Non-Returning Functions -
// Discovered" analyzer marks it non-returning, which cuts every caller short
// at its first message send. Turns that analyzer off, clears the flag, and
// disassembles the code after each call so the callers are whole again.
//@category BlueX
import ghidra.app.script.GhidraScript;
import ghidra.program.model.address.Address;
import ghidra.program.model.listing.*;
import ghidra.program.model.symbol.Reference;

public class FixKeMsgSend extends GhidraScript {
    @Override
    public void run() throws Exception {
        setAnalysisOption(currentProgram, "Non-Returning Functions - Discovered", "false");
        int n = 0;
        for (Function f : currentProgram.getFunctionManager().getFunctions(true)) {
            if (!f.getName().equals("ke_msg_send")) continue;
            f.setNoReturn(false);
            for (Reference r : getReferencesTo(f.getEntryPoint())) {
                if (!r.getReferenceType().isCall()) continue;
                Instruction call = getInstructionAt(r.getFromAddress());
                if (call == null) continue;
                call.setFlowOverride(ghidra.program.model.listing.FlowOverride.NONE);
                call.clearFallThroughOverride();
                Address next = call.getMaxAddress().add(1);
                if (getInstructionAt(next) == null) disassemble(next);
                n++;
            }
        }
        println("ke_msg_send call sites repaired: " + n);
    }
}
