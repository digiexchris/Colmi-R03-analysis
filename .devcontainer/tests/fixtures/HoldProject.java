// Test fixture for ghidra-project.bats: keeps the project open (locked) for the
// given number of seconds, standing in for a running Ghidra GUI.
//@category FOSSRing.Tests
import ghidra.app.script.GhidraScript;

public class HoldProject extends GhidraScript {
    @Override
    public void run() throws Exception {
        Thread.sleep(Long.parseLong(getScriptArgs()[0]) * 1000L);
    }
}
