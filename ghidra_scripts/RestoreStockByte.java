// The project imports atc1441's R02_3.00.06_FasterRawValuesMOD.bin, which
// differs from stock R02_3.00.06_240523.bin in one code byte (plus the OTA
// header CRC). Puts the stock value back so analysis describes stock firmware.
//@category BlueX
import ghidra.app.script.GhidraScript;
public class RestoreStockByte extends GhidraScript {
    @Override
    public void run() throws Exception {
        var at = toAddr(0x0080ca0aL);
        byte cur = getByte(at);
        if (cur == (byte) 0x20) {
            clearListing(at.subtract(1), at.add(1));
            setByte(at, (byte) 0x7d);
            setPreComment(at, "Stock value 0x7D (125). atc1441's FasterRawValues mod sets 0x20 (32).");
            disassemble(at.subtract(at.getOffset() & 1));
            println("restored stock byte at " + at);
        } else {
            println("byte at " + at + " is " + cur + ", left unchanged");
        }
    }
}
