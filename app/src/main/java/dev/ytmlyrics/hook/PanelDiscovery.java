package dev.ytmlyrics.hook;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static dev.ytmlyrics.hook.DexIndex.*;
import static dev.ytmlyrics.hook.DexReader.*;
import static dev.ytmlyrics.hook.HostDiscovery.*;
import static dev.ytmlyrics.hook.HostProfile.*;

/** Resolve the panel's protobuf-lite slots from their wire numbers, not declaration order or version. */
final class PanelDiscovery {
    static final int TITLE_HEADER = 138681548, EMPTY_BODY = 49399797;
    private static final int INT = 4, BOOL = 7, TEXT_VALUE = 8, MESSAGE = 9, ENUM = 12, ONEOF_MESSAGE = 60;
    private final DexIndex dex;

    PanelDiscovery(DexIndex dex) { this.dex = dex; }

    Protocol resolve(String model, String endpoint, Method open, Method register) {
        String base = dex.parent(model);
        expect(base != null && base.equals(dex.parent(dex.parent(endpoint))), "proto_base");
        String show = only(dex.roots(Anchor.SHOW), type -> base.equals(dex.parent(type)), "show");
        Code init = dex.code(only(dex.methods(show), m -> m.name().equals("<clinit>"), "show_init"));
        Method extend = only(init.calls, m -> m.owner().equals(base) && m.name().equals("newSingularGeneratedExtension"), "extension");
        Field extension = only(init.fields, f -> f.owner().equals(show) && f.type().equals(extend.result()), "show_extension");
        expect(init.reads(endpoint, instance(endpoint)) && dex.code(open).reads(show, extension.name()), "open_extension");
        String extensionType = dex.parent(extension.type());
        Method create = only(dex.methods(base), m -> m.name().equals("createBuilder") && m.args().isEmpty(), "create_builder");
        Method write = only(dex.roots(Anchor.WRITER).stream().filter(c -> create.result().equals(dex.parent(c)))
                        .flatMap(c -> dex.methods(c).stream()).toList(),
                m -> m.isPublic() && !m.isStatic() && m.is("V", extensionType, OBJECT), "write_extension");

        Schema panel = new Schema(model), command = new Schema(show);
        // 18 and 10 carry the same identifier in the panel and show command respectively.
        String identifier = only(command.types, panel.types::contains, "panel_identifier");
        Schema id = new Schema(identifier);
        Slot idKind = id.slot(1, ENUM, "I"), idString = id.slot(3, TEXT_VALUE, STRING);
        Slot title = panel.slot(2, MESSAGE, null), content = panel.slot(3, MESSAGE, null);
        Schema header = new Schema(title.field.type()), body = new Schema(content.field.type());
        String headerContent = header.variant(TITLE_HEADER), bodyContent = body.variant(EMPTY_BODY);
        Schema headerValue = new Schema(headerContent);
        Slot headerText = headerValue.slot(1, MESSAGE, null);
        Schema text = new Schema(headerText.field.type());
        Slot textValue = text.slot(4, TEXT_VALUE, STRING);
        Slot visual = panel.slot(5, INT, "I"), enabled = panel.slot(6, BOOL, "Z");
        Slot retain = panel.slot(15, BOOL, "Z"), update = panel.slot(20, BOOL, "Z");
        expect(dex.code(register).reads(model, update.field.name()), "registration_flag");
        Slot key = panel.oneOf(18);
        var fields = new PanelFields(visual.field.name(), retain.field.name(), update.field.name(),
                panel.mask(title, content, visual, enabled, retain, update));
        return new Protocol(name(base), name(write.owner()), name(extensionType), write.name(),
                id.message(idKind, idString), text.message(textValue), headerValue.message(headerText),
                header.choice(TITLE_HEADER), body.choice(EMPTY_BODY), name(bodyContent), instance(bodyContent),
                command.choice(10), extension.name(), instance(endpoint), instance(model), panel.presence,
                key.selector, key.field.name(), title.field.name(), content.field.name(), enabled.field.name(), fields);
    }

    private String instance(String type) {
        return only(dex.fields(type), f -> f.isStatic() && (f.flags() & 1) != 0 && type.equals(f.type()), "default_instance").name();
    }

    private record Slot(int kind, Field field, int bit, String selector) {}

    /** RawMessageInfo uses 13-bit chunks encoded as UTF-16 code units. */
    private static final class Numbers {
        private final String value;
        private int pos;
        Numbers(String value) { this.value = value; }
        int next() {
            int n = 0;
            for (int shift = 0; shift <= 26 && pos < value.length(); shift += 13) {
                int unit = value.charAt(pos++);
                if (unit < 0xd800) return n | (unit << shift);
                n |= (unit & 0x1fff) << shift;
            }
            throw new Mismatch("proto_number");
        }
    }

    private final class Schema {
        final String owner, presence;
        final Map<Integer, Slot> slots = new HashMap<>();
        final List<String> types;
        final Map<Integer, String> variants = new HashMap<>();

        Schema(String type) {
            owner = type;
            Method info = only(dex.methods(type), m -> m.name().equals("dynamicMethod") && m.args().size() == 3, "schema");
            Code code = dex.code(info);
            String encoded = only(code.strings, s -> s.length() >= 10 && s.charAt(0) <= 7, "message_info");
            List<String> names = code.strings.stream().filter(s -> !s.equals(encoded)).toList();
            types = code.classes.stream().filter(c -> !c.equals(owner)).toList();
            Numbers numbers = new Numbers(encoded);
            numbers.next(); // syntax / flags
            int count = numbers.next(), choices = numbers.next(), masks = numbers.next();
            expect(count > 0 && count <= 1024 && choices >= 0 && choices <= 32 && masks >= 0 && masks <= 32, "proto_size");
            for (int i = 0; i < 6; i++) numbers.next(); // range, table size, map/repeated/initialization counts
            int index = 2 * choices + masks;
            expect(index <= names.size(), "proto_slots");
            presence = masks == 0 ? null : names.get(choices * 2);
            if (presence != null) field(presence, "I");
            for (int i = 0; i < count; i++) {
                int number = numbers.next(), flags = numbers.next(), kind = flags & 255;
                Slot slot;
                if (kind >= 51) {
                    int choice = numbers.next();
                    expect(choice >= 0 && choice < choices, "oneof_index");
                    String selector = names.get(choice * 2 + 1);
                    field(selector, "I");
                    slot = new Slot(kind, field(names.get(choice * 2), OBJECT), -1, selector);
                    // Pure message unions have one class literal per alternative. Do not guess if
                    // optimization coalesced literals or introduced a different field layout.
                    if (kind == ONEOF_MESSAGE && types.size() == count) variants.put(number, types.get(i));
                } else {
                    expect(index < names.size(), "schema_names");
                    int bit = (flags & 0x1000) == 0 ? -1 : numbers.next();
                    slot = new Slot(kind, field(names.get(index++), null), bit, null);
                }
                expect(slots.put(number, slot) == null, "duplicate_wire_field");
            }
            expect(index == names.size(), "schema_extra_names");
        }

        private Field field(String name, String type) {
            return only(dex.fields(owner), f -> !f.isStatic() && f.name().equals(name)
                    && (type == null || type.equals(f.type())), "proto_field");
        }

        Slot slot(int number, int kind, String type) {
            Slot slot = slots.get(number);
            expect(slot != null && slot.kind == kind && (type == null || type.equals(slot.field.type())), "wire_" + number);
            return slot;
        }

        Slot oneOf(int number) { return slot(number, ONEOF_MESSAGE, OBJECT); }
        String variant(int number) {
            oneOf(number);
            expect(variants.containsKey(number), "union_type");
            return variants.get(number);
        }

        int mask(Slot... selected) {
            int bits = 0;
            for (Slot slot : selected) {
                expect(presence != null && slot.bit >= 0 && slot.bit < 32 && (bits & 1 << slot.bit) == 0, "presence_bit");
                bits |= 1 << slot.bit;
            }
            return bits;
        }

        Message message(Slot... fields) {
            return new Message(name(owner), instance(owner), presence, mask(fields),
                    fields[0].field.name(), fields.length == 1 ? null : fields[1].field.name());
        }

        Message choice(int number) {
            Slot slot = oneOf(number);
            return new Message(name(owner), instance(owner), null, 0, slot.selector, slot.field.name());
        }
    }
}
