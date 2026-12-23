// Creates user-defined labels from "address=name" arguments, making each the
// primary symbol at its address. Existing user labels are left alone.
// Headless: -postScript ApplyLabels.java 0x81f930=g_SleepStageTable ...
//@category BlueX

import ghidra.app.script.GhidraScript;
import ghidra.program.model.address.Address;
import ghidra.program.model.symbol.SourceType;
import ghidra.program.model.symbol.Symbol;

public class ApplyLabels extends GhidraScript {
    @Override
    protected void run() throws Exception {
        for (String arg : getScriptArgs()) {
            String[] kv = arg.split("=", 2);
            Address a = toAddr(Long.decode(kv[0]));
            Symbol s = currentProgram.getSymbolTable().getPrimarySymbol(a);
            if (s != null && s.getSource() == SourceType.USER_DEFINED) {
                println("kept " + s.getName() + " at " + a);
                continue;
            }
            createLabel(a, kv[1], true, SourceType.USER_DEFINED);
            println("labelled " + a + " " + kv[1]);
        }
    }
}
