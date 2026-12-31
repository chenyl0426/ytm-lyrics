package dev.ytmlyrics.hook;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Read-only standard DEX tables. The initial pass visits encoded members by index, without
 * materializing a reflection object or a disassembly for every method in the process.
 */
final class DexReader {
    static final class UnsupportedVersion extends IOException {}
    private final byte[] data;
    private final int limit;
    private final int stringTable, typeTable, protoTable, fieldTable, methodTable, classTable;
    private final String[] strings, types;
    private final Signature[] prototypes;
    final int classCount, fieldCount, methodCount;

    DexReader(byte[] bytes, int size) throws IOException {
        data = bytes;
        limit = size;
        if (size < 112 || size > data.length || data[7] != 0) throw new IOException("Bad DEX header");
        String magic = new String(data, 0, 7, StandardCharsets.US_ASCII);
        if (!List.of("dex\n035", "dex\n037", "dex\n038", "dex\n039", "dex\n040").contains(magic)) {
            if (magic.matches("dex\n[0-9]{3}")) throw new UnsupportedVersion();
            throw new IOException("Bad DEX magic");
        }
        if (i32(32) != limit || i32(36) != 112 || i32(40) != 0x12345678) throw new IOException("Bad DEX header");
        stringTable = table(56, 4, 1_000_000);
        typeTable = table(64, 4, 65536);
        protoTable = table(72, 12, 65536);
        fieldTable = table(80, 8, 65536);
        methodTable = table(88, 8, 65536);
        classTable = table(96, 32, 65536);
        strings = new String[i32(56)];
        types = new String[i32(64)];
        prototypes = new Signature[i32(72)];
        fieldCount = i32(80);
        methodCount = i32(88);
        classCount = i32(96);
    }

    private int table(int offset, int stride, int max) throws IOException {
        int count = i32(offset), start = i32(offset + 4);
        if (count < 0 || count > max || start < 0 || (count != 0 && start < 112)
                || (long) start + (long) count * stride > limit) throw new IOException("Bad DEX table");
        return start;
    }

    private int u16(int at) {
        if (at < 0 || at > limit - 2) throw new IllegalArgumentException("Bad DEX offset");
        return (data[at] & 255) | (data[at + 1] & 255) << 8;
    }
    private int i32(int at) { return u16(at) | u16(at + 2) << 16; }

    private final class Cursor {
        int pos;
        Cursor(int pos) { this.pos = pos; }

        int next() {
            int n = 0;
            for (int shift = 0; shift <= 28; shift += 7) {
                if (pos >= limit) throw new IllegalArgumentException("Truncated DEX integer");
                int b = data[pos++] & 255;
                n |= (b & 127) << shift;
                if (b < 128) return n;
            }
            throw new IllegalArgumentException("Unterminated DEX integer");
        }
    }

    // DEX uses modified UTF-8, including C0 80 for zero in protobuf message-info strings.
    String string(int index) {
        if (strings[index] != null) return strings[index];
        Cursor cursor = new Cursor(i32(stringTable + index * 4));
        int length = cursor.next(), at = cursor.pos;
        if (length < 0 || length > 1_000_000 || length >= limit - at)
            throw new IllegalArgumentException("Bad DEX string");
        if (data[at + length] == 0) {
            return strings[index] = new String(data, at, length, StandardCharsets.UTF_8);
        }
        char[] chars = new char[length];
        for (int i = 0; i < length; i++) {
            int a = data[at++] & 255;
            if (a > 0 && a < 128) chars[i] = (char) a;
            else if ((a & 0xe0) == 0xc0) chars[i] = (char) ((a & 31) << 6 | continuation(at++));
            else if ((a & 0xf0) == 0xe0) {
                int b = continuation(at++);
                chars[i] = (char) ((a & 15) << 12 | b << 6 | continuation(at++));
            } else throw new IllegalArgumentException("Bad DEX encoding");
        }
        if (at >= limit || data[at] != 0) throw new IllegalArgumentException("Bad DEX string length");
        return strings[index] = new String(chars);
    }

    private int continuation(int offset) {
        int b = data[offset] & 255;
        if ((b & 0xc0) != 0x80) throw new IllegalArgumentException("Bad DEX continuation");
        return b & 63;
    }

    int stringIndex(String value) {
        int lo = 0, hi = strings.length - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            int cmp = string(mid).compareTo(value);
            if (cmp == 0) return mid;
            if (cmp < 0) lo = mid + 1;
            else hi = mid - 1;
        }
        return -1;
    }

    String type(int index) {
        if (index == -1) return null;
        if (types[index] == null) types[index] = string(i32(typeTable + index * 4));
        return types[index];
    }

    private List<String> typeList(int offset) {
        if (offset == 0) return List.of();
        int size = i32(offset);
        if (size < 0 || size > 65536) throw new IllegalArgumentException("Bad DEX type list");
        List<String> values = new ArrayList<>(size);
        for (int i = 0; i < size; i++) values.add(type(u16(offset + 4 + 2 * i)));
        return values;
    }

    record Signature(String result, List<String> args) {
        boolean is(String returns, String... parameters) {
            return result.equals(returns) && args.equals(List.of(parameters));
        }
    }

    record Field(String owner, String name, String type, int flags) {
        boolean isStatic() { return (flags & 8) != 0; }
    }

    record Method(String owner, String name, Signature signature, int flags, int code) {
        String result() { return signature.result(); }
        List<String> args() { return signature.args(); }
        boolean is(String returns, String... parameters) { return signature.is(returns, parameters); }
        boolean isStatic() { return (flags & 8) != 0; }
        boolean isPublic() { return (flags & 1) != 0; }
    }

    String className(int id) { return type(i32(classTable + 32 * id)); }
    String parent(int id) { return type(i32(classTable + 32 * id + 8)); }
    List<String> interfaces(int id) { return typeList(i32(classTable + 32 * id + 12)); }
    String fieldType(int id) { return type(u16(fieldTable + id * 8 + 2)); }
    int methodNameId(int id) { return i32(methodTable + 8 * id + 4); }
    String methodOwner(int id) { return type(u16(methodTable + 8 * id)); }

    Signature signature(int id) {
        int index = u16(methodTable + 8 * id + 2);
        if (prototypes[index] == null) {
            int offset = protoTable + index * 12;
            prototypes[index] = new Signature(type(i32(offset + 4)), typeList(i32(offset + 8)));
        }
        return prototypes[index];
    }

    Field field(int id, int flags) {
        int offset = fieldTable + 8 * id;
        return new Field(type(u16(offset)), string(i32(offset + 4)), fieldType(id), flags);
    }

    Method method(int id, int flags, int code) {
        return new Method(methodOwner(id), string(methodNameId(id)), signature(id), flags, code);
    }

    interface Visitor {
        void field(int id, int flags);
        void method(int id, int flags, int code);
    }

    void visit(int classId, Visitor visitor) {
        int offset = i32(classTable + classId * 32 + 24);
        if (offset == 0) return;
        Cursor cursor = new Cursor(offset);
        int statics = cursor.next(), members = cursor.next(), direct = cursor.next(), virtual = cursor.next();
        for (int group = 0; group < 4; group++) {
            int count = switch (group) { case 0 -> statics; case 1 -> members; case 2 -> direct; default -> virtual; };
            int limit = group < 2 ? fieldCount : methodCount;
            if (count < 0 || count > limit) throw new IllegalArgumentException("Bad DEX member count");
            int index = 0;
            for (int i = 0; i < count; i++) {
                index += cursor.next();
                if (index < 0 || index >= limit) throw new IllegalArgumentException("Bad DEX member index");
                int flags = cursor.next();
                if (group < 2) visitor.field(index, flags);
                else visitor.method(index, flags, cursor.next());
            }
        }
    }

    // Width in 16-bit code units, indexed by opcode. Payloads have their own length.
    private static final String WIDTHS =
            "1123123123111111" + "1112322352232112" + "2122333112333222" + "2222222222222211" +
            "1111222222222222" + "2222222222222222" + "2222222222222233" + "3331333331111111" +
            "1111111111111111" + "2222222222222222" + "2222222222222222" + "1111111111111111" +
            "1111111111111111" + "2222222222222222" + "2222111111111111" + "1111111111443322";

    interface Instruction { void accept(int opcode, int value); }

    void instructions(int code, Instruction consumer) {
        if (code == 0) return;
        int start = code + 16, units = i32(code + 12);
        if (units < 0 || units > (limit - start) / 2) throw new IllegalArgumentException("Bad DEX code");
        int end = start + units * 2;
        for (int at = start; at < end;) {
            int word = u16(at), op = word & 255;
            long width = WIDTHS.charAt(op) - '0';
            if (op == 0 && word != 0) {
                int size = u16(at + 2);
                width = switch (word) {
                    case 0x100 -> 4L + 2L * size;
                    case 0x200 -> 2L + 4L * size;
                    case 0x300 -> 4L + ((i32(at + 4) & 0xffffffffL) * size + 1) / 2;
                    default -> throw new IllegalArgumentException("Unknown DEX payload");
                };
            }
            if (width > (end - at) / 2) throw new IllegalArgumentException("Truncated DEX instruction");
            switch (op) {
                case 0x12 -> consumer.accept(op, (short) word >> 12);
                case 0x13 -> consumer.accept(op, (short) u16(at + 2));
                case 0x14, 0x1b -> consumer.accept(op, i32(at + 2));
                case 0x15 -> consumer.accept(op, u16(at + 2) << 16);
                case 0x1a, 0x1c, 0x1f, 0x22 -> consumer.accept(op, u16(at + 2));
                default -> {
                    if (op >= 0x52 && op <= 0x72 || op >= 0x74 && op <= 0x78)
                        consumer.accept(op, u16(at + 2));
                }
            }
            at += (int) width * 2;
        }
    }
}
