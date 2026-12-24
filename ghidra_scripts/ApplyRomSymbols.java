// Names a ROM from its SDK's symbol table, without needing a dump of the ROM:
// a function Ghidra already has at a symbol's address (made where the
// application calls into ROM) is renamed, and every other symbol becomes a
// label. Names come in as IMPORTED, so they never replace a name given by
// hand. Reads either format:
//   armlink symdefs   0x00004927 T SystemCall_Stack    (T marks code)
//   GNU ld            SystemCall_Stack = 0x00004927 ;  (odd address = Thumb code)
// Code addresses drop the Thumb bit.
//
// Headless: -postScript ApplyRomSymbols.java <symbol file>
//@category FOSSRing

import ghidra.app.script.GhidraScript;
import ghidra.program.model.address.Address;
import ghidra.program.model.listing.Function;
import ghidra.program.model.symbol.SourceType;
import ghidra.program.model.symbol.Symbol;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class ApplyRomSymbols extends GhidraScript {
    private static final Pattern SYMDEFS = Pattern.compile("^\\s*(0x[0-9a-fA-F]+)\\s+([A-Za-z])\\s+(\\S+)\\s*$");
    private static final Pattern GNU = Pattern.compile("^\\s*([A-Za-z_.$][\\w.$]*)\\s*=\\s*(0x[0-9a-fA-F]+)\\s*;.*$");

    @Override
    protected void run() throws Exception {
        String[] args = getScriptArgs();
        if (args.length != 1) {
            throw new IllegalArgumentException("usage: ApplyRomSymbols.java <symbol file>");
        }
        int renamed = 0;
        int labels = 0;
        int kept = 0;
        int lines = 0;
        for (String line : Files.readAllLines(Path.of(args[0]))) {
            String name;
            long value;
            boolean code;
            Matcher m = SYMDEFS.matcher(line);
            Matcher g = GNU.matcher(line);
            if (m.matches()) {
                value = Long.decode(m.group(1));
                name = m.group(3);
                code = m.group(2).equalsIgnoreCase("T");
            } else if (g.matches()) {
                name = g.group(1);
                value = Long.decode(g.group(2));
                code = (value & 1) == 1;
            } else {
                continue;
            }
            lines++;
            Address at = toAddr(code ? value & ~1L : value);
            if (currentProgram.getMemory().getBlock(at) == null) {
                continue;  // outside the program's memory map
            }
            Function f = code ? getFunctionAt(at) : null;
            if (f != null) {
                if (f.getSymbol().getSource() == SourceType.DEFAULT) {
                    f.setName(name, SourceType.IMPORTED);
                    renamed++;
                } else if (!f.getName().equals(name)) {
                    kept++;
                }
                continue;
            }
            boolean present = false;
            for (Symbol s : currentProgram.getSymbolTable().getSymbols(at)) {
                present |= s.getName().equals(name);
            }
            if (!present) {
                createLabel(at, name, false, SourceType.IMPORTED);
                labels++;
            }
        }
        println("ROM symbols: " + lines + " read, " + renamed + " functions named, " + labels
            + " labels added, " + kept + " functions kept their names");
    }
}
