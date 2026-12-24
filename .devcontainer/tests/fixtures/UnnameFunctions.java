// Test fixture for llm-name.bats: gives the functions at the given addresses
// back Ghidra's default name, in the global namespace, with no stored
// signature and no plate comment, as if analysis had just found them.
//@category FOSSRing.Tests

import ghidra.app.script.GhidraScript;
import ghidra.program.model.data.DataType;
import ghidra.program.model.listing.CodeUnit;
import ghidra.program.model.listing.Function;
import ghidra.program.model.listing.Variable;
import ghidra.program.model.symbol.SourceType;
import ghidra.program.model.symbol.SymbolUtilities;
import java.util.ArrayList;

public class UnnameFunctions extends GhidraScript {
    @Override
    public void run() throws Exception {
        for (String arg : getScriptArgs()) {
            Function f = getFunctionAt(toAddr(Long.decode(arg)));
            f.getSymbol().setNameAndNamespace(SymbolUtilities.getDefaultFunctionName(f.getEntryPoint()),
                currentProgram.getGlobalNamespace(), SourceType.DEFAULT);
            currentProgram.getListing().setComment(f.getEntryPoint(), CodeUnit.PLATE_COMMENT, null);
            f.replaceParameters(new ArrayList<Variable>(), Function.FunctionUpdateType.DYNAMIC_STORAGE_ALL_PARAMS,
                true, SourceType.DEFAULT);
            f.setReturnType(DataType.DEFAULT, SourceType.DEFAULT);
            f.setCallingConvention(Function.UNKNOWN_CALLING_CONVENTION_STRING);
            f.setSignatureSource(SourceType.DEFAULT);
            println("unnamed " + f.getName());
        }
    }
}
