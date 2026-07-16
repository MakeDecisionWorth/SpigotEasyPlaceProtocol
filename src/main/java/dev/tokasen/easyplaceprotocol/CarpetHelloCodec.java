package dev.tokasen.easyplaceprotocol;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;

/**
 * carpet:hello payloads in the modern (MC 1.20.2+, fabric-carpet "move handshake to data") wire
 * format: single network-NBT compounds with an unnamed root ({@code {"69"/"420"/"Rules": ...}}).
 * Carpet clients decode the channel with an NBT codec, so non-NBT bytes would disconnect them.
 * NBT strings are exactly {@link DataOutputStream#writeUTF}.
 */
final class CarpetHelloCodec {

    private static final byte TAG_END = 0x00;
    private static final byte TAG_STRING = 0x08;
    private static final byte TAG_COMPOUND = 0x0A;

    private CarpetHelloCodec() {}

    /** {@code {"69": version}} — server→client HI. */
    static byte[] writeHello(String version) throws IOException {
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(raw);
        out.writeByte(TAG_COMPOUND); // unnamed root
        writeStringEntry(out, "69", version);
        out.writeByte(TAG_END);
        return raw.toByteArray();
    }

    /** {@code {"Rules": {"accurateBlockPlacement": {Value, Manager, Rule}}}} — rule sync (compound keyed by rule name). */
    static byte[] writeRules() throws IOException {
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(raw);
        out.writeByte(TAG_COMPOUND); // unnamed root
        out.writeByte(TAG_COMPOUND);
        out.writeUTF("Rules");
        out.writeByte(TAG_COMPOUND);
        out.writeUTF("accurateBlockPlacement");
        writeStringEntry(out, "Value", "true");
        writeStringEntry(out, "Manager", "carpet");
        writeStringEntry(out, "Rule", "accurateBlockPlacement");
        out.writeByte(TAG_END); // end accurateBlockPlacement
        out.writeByte(TAG_END); // end Rules
        out.writeByte(TAG_END); // end root
        return raw.toByteArray();
    }

    /** True if the payload is a compound containing the {@code "420"} (HELLO) key. */
    static boolean isHello(byte[] payload) {
        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload));
            if (in.readByte() != TAG_COMPOUND) {
                return false;
            }
            byte type;
            while ((type = in.readByte()) != TAG_END) {
                // HELLO is a flat compound of string entries
                if (type != TAG_STRING) {
                    return false;
                }
                String name = in.readUTF();
                in.readUTF();
                if ("420".equals(name)) {
                    return true;
                }
            }
            return false;
        } catch (IOException e) {
            return false;
        }
    }

    /** True on MC 1.20.2+ (NBT format). Accepts Bukkit version strings like "1.20.1-R0.1" or "26.2-R0.1". */
    static boolean isModernWireFormat(String bukkitVersion) {
        String[] parts = bukkitVersion.split("-", 2)[0].split("\\.");
        int major = parseAt(parts, 0);
        int minor = parseAt(parts, 1);
        int patch = parseAt(parts, 2);
        if (major != 1) {
            return major > 1;
        }
        if (minor != 20) {
            return minor > 20;
        }
        return patch >= 2;
    }

    private static void writeStringEntry(DataOutputStream out, String name, String value) throws IOException {
        out.writeByte(TAG_STRING);
        out.writeUTF(name);
        out.writeUTF(value);
    }

    private static int parseAt(String[] parts, int index) {
        if (index >= parts.length) {
            return 0;
        }
        try {
            return Integer.parseInt(parts[index].trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
