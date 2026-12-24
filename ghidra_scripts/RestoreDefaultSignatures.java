// Run by tools/ghidra-project after it imports a program from its XML export.
// A function with no stored signature (source DEFAULT) is exported without one,
// and Ghidra's XML loader then gives it a stored "undefined NAME(void)". That
// signature (with custom variable storage turned on) carries no information but
// locks the prototype, so the decompiler stops inferring the function's
// parameters and every call loses its arguments. This script puts such
// functions back to DEFAULT. A function whose signature says anything more (a
// return type, parameters, varargs, a calling convention) keeps it.
// Headless: -postScript RestoreDefaultSignatures.java
//@category FOSSRing
import ghidra.app.script.GhidraScript;
import ghidra.program.model.data.Undefined;
import ghidra.program.model.listing.Function;
import ghidra.program.model.symbol.SourceType;

public class RestoreDefaultSignatures extends GhidraScript {
    @Override
    public void run() throws Exception {
        int restored = 0;
        for (Function f : currentProgram.getFunctionManager().getFunctions(true)) {
            if (f.getSignatureSource() == SourceType.DEFAULT
                    || f.getParameterCount() != 0
                    || f.hasVarArgs()
                    || !Undefined.isUndefined(f.getReturnType())
                    || f.getReturnType().getLength() > 1
                    || !f.getPrototypeString(false, false).equals("undefined " + f.getName() + "(void)")) {
                continue;
            }
            f.setCustomVariableStorage(false);
            f.setSignatureSource(SourceType.DEFAULT);
            restored++;
        }
        println("restored " + restored + " unstored signatures");
    }
}
