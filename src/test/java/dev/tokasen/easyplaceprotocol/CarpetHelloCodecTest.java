package dev.tokasen.easyplaceprotocol;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CarpetHelloCodecTest {

    @Test
    void writeHelloProducesUnnamedRootCompound() throws IOException {
        // {"69": "SPIGOT-ABP"} in 1.20.2+ network NBT: unnamed root compound, one string entry.
        byte[] expected = {
                0x0A,                                     // TAG_Compound (unnamed root)
                0x08,                                     // TAG_String
                0x00, 0x02, '6', '9',                     // name "69"
                0x00, 0x0A, 'S', 'P', 'I', 'G', 'O', 'T', '-', 'A', 'B', 'P', // value
                0x00                                      // TAG_End
        };
        assertArrayEquals(expected, CarpetHelloCodec.writeHello("SPIGOT-ABP"));
    }

    @Test
    void writeRulesMatchesModernCarpetStructure() throws IOException {
        // {"Rules": {"accurateBlockPlacement": {"Value": "true", "Manager": "carpet", "Rule": "accurateBlockPlacement"}}}
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(raw);
        out.writeByte(0x0A);                              // unnamed root
        out.writeByte(0x0A);
        out.writeUTF("Rules");
        out.writeByte(0x0A);
        out.writeUTF("accurateBlockPlacement");
        out.writeByte(0x08);
        out.writeUTF("Value");
        out.writeUTF("true");
        out.writeByte(0x08);
        out.writeUTF("Manager");
        out.writeUTF("carpet");
        out.writeByte(0x08);
        out.writeUTF("Rule");
        out.writeUTF("accurateBlockPlacement");
        out.writeByte(0x00);                              // end accurateBlockPlacement
        out.writeByte(0x00);                              // end Rules
        out.writeByte(0x00);                              // end root
        assertArrayEquals(raw.toByteArray(), CarpetHelloCodec.writeRules());
    }

    @Test
    void isHelloAcceptsModernHelloPayloads() throws IOException {
        assertTrue(CarpetHelloCodec.isHello(flatStringCompound("420", "1.4.128")));
        assertTrue(CarpetHelloCodec.isHello(flatStringCompound("packetCounts", "x", "420", "1.4.128")));
    }

    @Test
    void isHelloRejectsEverythingElse() throws IOException {
        assertFalse(CarpetHelloCodec.isHello(CarpetHelloCodec.writeHello("SPIGOT-ABP"))); // HI, not HELLO
        assertFalse(CarpetHelloCodec.isHello(flatStringCompound("69", "carpet")));
        assertFalse(CarpetHelloCodec.isHello(new byte[0]));
        assertFalse(CarpetHelloCodec.isHello(new byte[] {0x45, 0x05, 'h', 'e', 'l', 'l', 'o'})); // legacy varint 69
        assertFalse(CarpetHelloCodec.isHello(new byte[] {0x0A, 0x08, 0x00, 0x03, '4', '2'}));   // truncated
    }

    @Test
    void modernWireFormatStartsAt1_20_2() {
        assertFalse(CarpetHelloCodec.isModernWireFormat("1.20-R0.1-SNAPSHOT"));
        assertFalse(CarpetHelloCodec.isModernWireFormat("1.20.1-R0.1-SNAPSHOT"));
        assertTrue(CarpetHelloCodec.isModernWireFormat("1.20.2-R0.1-SNAPSHOT"));
        assertTrue(CarpetHelloCodec.isModernWireFormat("1.20.4-R0.1-SNAPSHOT"));
        assertTrue(CarpetHelloCodec.isModernWireFormat("1.21-R0.1-SNAPSHOT"));
        assertTrue(CarpetHelloCodec.isModernWireFormat("1.21.8-R0.1-SNAPSHOT"));
        assertTrue(CarpetHelloCodec.isModernWireFormat("26.1.2-R0.1-SNAPSHOT"));
        assertTrue(CarpetHelloCodec.isModernWireFormat("26.2-R0.1-SNAPSHOT"));
    }

    /** Builds an unnamed-root compound of string entries from name/value pairs. */
    private static byte[] flatStringCompound(String... namesAndValues) throws IOException {
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(raw);
        out.writeByte(0x0A);
        for (int i = 0; i < namesAndValues.length; i += 2) {
            out.writeByte(0x08);
            out.writeUTF(namesAndValues[i]);
            out.writeUTF(namesAndValues[i + 1]);
        }
        out.writeByte(0x00);
        return raw.toByteArray();
    }
}
