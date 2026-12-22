// Fills the ROM block (0x00000000, 128 KB) with a ROM dump and applies the
// BlueX SDK's ROM symbol table (armlink symdefs, rom_syms_armcc.txt), so calls
// from the application into the ROM BLE stack and C library are named.
// Headless: -postScript LoadRF03Rom.java <rom.bin> <rom_syms_armcc.txt>
//@category BlueX
import ghidra.app.script.GhidraScript;
import ghidra.program.model.address.Address;
import ghidra.program.model.mem.*;
import ghidra.program.model.symbol.SourceType;
import ghidra.program.model.lang.Register;
import java.math.BigInteger;
import java.nio.file.*;
import java.util.List;

public class LoadRF03Rom extends GhidraScript {
    @Override
    public void run() throws Exception {
        String[] a = getScriptArgs();
        byte[] rom = Files.readAllBytes(Path.of(a[0]));
        Memory mem = currentProgram.getMemory();
        MemoryBlock b = mem.getBlock(toAddr(0));
        if (b == null) { printerr("no ROM block at 0"); return; }
        if (!b.isInitialized()) {
            b = mem.convertToInitialized(b, (byte) 0);
        }
        mem.setBytes(toAddr(0), rom, 0, (int) Math.min(rom.length, b.getSize()));
        println("ROM bytes loaded: " + rom.length);

        Register tmode = currentProgram.getRegister("TMode");
        int funcs = 0, labels = 0;
        List<String> lines = Files.readAllLines(Path.of(a[1]));
        for (String line : lines) {
            String[] f = line.trim().split("\\s+");
            if (f.length < 3 || !f[0].startsWith("0x")) continue;
            long v = Long.decode(f[0]);
            String type = f[1], name = f[2];
            if (type.equals("T")) {
                Address at = toAddr(v & ~1L);
                if (getInstructionAt(at) == null) {
                    currentProgram.getProgramContext().setValue(tmode, at, at, BigInteger.ONE);
                    disassemble(at);
                }
                if (getFunctionAt(at) == null) {
                    createFunction(at, name);
                } else {
                    getFunctionAt(at).setName(name, SourceType.IMPORTED);
                }
                funcs++;
            } else {
                createLabel(toAddr(v), name, true, SourceType.IMPORTED);
                labels++;
            }
        }
        println("ROM symbols: " + funcs + " functions, " + labels + " data labels");
    }
}
