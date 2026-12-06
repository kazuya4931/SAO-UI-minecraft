package com.saoui.menu;

import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.text.Text;
import net.minecraft.text.TranslatableTextContent;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Network payloads synchronizing players' open 3D curved SAO holographic menus with live text,
 * real row icons, lock states, privacy toggle, and dual-language encoding (MC 1.20.1).
 */
public final class MenuStatePayloads {
    private MenuStatePayloads() {}

    public static final int MAX_ROWS = 8;
    public static final int MAX_CARD_LINES = 4;

    // Shared icon IDs matching SaoMenuScreen.Icon and SaoMenuHologramRenderer.drawIcon 1:1
    public static final int ICON_PLAYER = 0;
    public static final int ICON_ITEMS = 1;
    public static final int ICON_PARTY = 2;
    public static final int ICON_SETTINGS = 3;
    public static final int ICON_LOGOUT = 4;
    public static final int ICON_STAT_LV = 5;
    public static final int ICON_STAT_HP = 6;
    public static final int ICON_STAT_DEF = 7;
    public static final int ICON_STAT_ATK = 8;
    public static final int ICON_QUESTS = 9;
    public static final int ICON_PLUS = 10;
    public static final int ICON_INVITE = 11;
    public static final int ICON_CLOSE = 12;
    public static final int ICON_SWORD = 13;
    public static final int MAX_ICON_ID = 13;

    private static final String KEY_PREFIX = "@k:";
    private static final char ARG_SEP = '\u001F';
    private static final char FALLBACK_SEP = '\u001E';

    /**
     * Encodes a {@link Text} so receivers can render it either in the viewer's own language
     * (via the translation key & args) or in the operator's original language (fallback text).
     */
    public static String encodeText(Text text) {
        if (text == null) return "";
        String fallback = text.getString();
        if (text.getContent() instanceof TranslatableTextContent tc) {
            String key = tc.getKey();
            if (key != null && !key.isEmpty()) {
                StringBuilder sb = new StringBuilder(key.length() + fallback.length() + 12);
                sb.append(KEY_PREFIX).append(key);
                Object[] args = tc.getArgs();
                if (args != null) {
                    for (Object a : args) {
                        String argStr = a instanceof Text t ? t.getString() : String.valueOf(a);
                        sb.append(ARG_SEP).append(argStr.replace(ARG_SEP, ' ').replace(FALLBACK_SEP, ' '));
                    }
                }
                sb.append(FALLBACK_SEP).append(fallback.replace(FALLBACK_SEP, ' '));
                return sb.toString();
            }
        }
        return fallback;
    }

    /** Convenience helper for encoding a translation key with arguments. */
    public static String encodeKey(String key, Object... args) {
        return encodeText(Text.translatable(key, args));
    }

    /** Resolves an encoded text string according to the viewer's language preference. */
    public static String resolveText(String encoded, boolean followViewerLanguage) {
        if (encoded == null || encoded.isEmpty()) return "";
        if (!encoded.startsWith(KEY_PREFIX)) return encoded;
        int sep = encoded.indexOf(FALLBACK_SEP);
        if (sep < 0) return encoded;
        String fallback = encoded.substring(sep + 1);
        if (!followViewerLanguage) return fallback;

        String spec = encoded.substring(KEY_PREFIX.length(), sep);
        if (spec.isEmpty()) return fallback;
        int firstArg = spec.indexOf(ARG_SEP);
        if (firstArg < 0) {
            return Text.translatable(spec).getString();
        }
        String key = spec.substring(0, firstArg);
        String rest = spec.substring(firstArg + 1);
        String[] parts = rest.split(String.valueOf(ARG_SEP), -1);
        Object[] args = new Object[parts.length];
        System.arraycopy(parts, 0, args, 0, parts.length);
        return Text.translatable(key, args).getString();
    }

    public record RowEntry(String label, String value, int iconId, int flags) {
        public static final int FLAG_HIGHLIGHT = 1;
        public static final int FLAG_DANGER = 2;
        public static final int FLAG_LOCKED = 4;
        public static final int FLAG_VALUE_ON = 8;

        public boolean isHighlight() {
            return (flags & FLAG_HIGHLIGHT) != 0;
        }

        public boolean isDanger() {
            return (flags & FLAG_DANGER) != 0;
        }

        public boolean isLocked() {
            return (flags & FLAG_LOCKED) != 0;
        }

        public boolean isValueOn() {
            return (flags & FLAG_VALUE_ON) != 0;
        }

        public RowEntry sanitized(boolean stripText) {
            return new RowEntry(
                    stripText ? "" : clipEncoded(label, 96),
                    stripText ? "" : clipEncoded(value, 48),
                    MathHelper.clamp(iconId, 0, MAX_ICON_ID),
                    flags & 0x0F
            );
        }
    }

    public static final MenuSnapshot CLOSED = new MenuSnapshot(
            false, -1, 0, 0, 0, 0, 0, 0, 0f, false,
            List.of(), List.of(), List.of(), 0, 0,
            "", List.of(), "", ""
    );

    public record MenuSnapshot(
            boolean open,
            int activeCat,
            int subDepth,
            int selectedNode,
            int dialogKind,
            int l2Rows,
            int l3Rows,
            int l4Rows,
            float yaw,
            boolean hideText,
            List<RowEntry> l2Items,
            List<RowEntry> l3Items,
            List<RowEntry> l4Items,
            int l3ParentRow,
            int l4ParentRow,
            String cardTitle,
            List<String> cardLines,
            String dialogTitle,
            String dialogBody
    ) {
        public MenuSnapshot sanitized() {
            if (!open) return CLOSED;
            float cleanYaw = Float.isFinite(yaw) ? MathHelper.wrapDegrees(yaw) : 0f;
            List<RowEntry> cleanL2 = sanitizeRows(l2Items, hideText);
            List<RowEntry> cleanL3 = sanitizeRows(l3Items, hideText);
            List<RowEntry> cleanL4 = sanitizeRows(l4Items, hideText);
            List<String> cleanCardLines = hideText ? List.of() : sanitizeLines(cardLines);
            int cL2 = cleanL2.isEmpty() ? MathHelper.clamp(l2Rows, 0, MAX_ROWS) : cleanL2.size();
            int cL3 = cleanL3.isEmpty() ? MathHelper.clamp(l3Rows, 0, MAX_ROWS) : cleanL3.size();
            int cL4 = cleanL4.isEmpty() ? MathHelper.clamp(l4Rows, 0, MAX_ROWS) : cleanL4.size();
            return new MenuSnapshot(
                    true,
                    MathHelper.clamp(activeCat, -1, 4),
                    MathHelper.clamp(subDepth, 0, 3),
                    MathHelper.clamp(selectedNode, 0, 9),
                    MathHelper.clamp(dialogKind, 0, 2),
                    cL2,
                    cL3,
                    cL4,
                    cleanYaw,
                    hideText,
                    cleanL2,
                    cleanL3,
                    cleanL4,
                    MathHelper.clamp(l3ParentRow, 0, Math.max(0, cL2 - 1)),
                    MathHelper.clamp(l4ParentRow, 0, Math.max(0, cL3 - 1)),
                    hideText ? "" : clipEncoded(cardTitle, 64),
                    cleanCardLines,
                    hideText ? "" : clipEncoded(dialogTitle, 64),
                    hideText ? "" : clipEncoded(dialogBody, 144)
            );
        }

        public boolean sameVisualState(MenuSnapshot other) {
            if (other == null) return false;
            if (open != other.open) return false;
            if (!open) return true;
            return activeCat == other.activeCat
                    && subDepth == other.subDepth
                    && selectedNode == other.selectedNode
                    && dialogKind == other.dialogKind
                    && l2Rows == other.l2Rows
                    && l3Rows == other.l3Rows
                    && l4Rows == other.l4Rows
                    && hideText == other.hideText
                    && l3ParentRow == other.l3ParentRow
                    && l4ParentRow == other.l4ParentRow
                    && Math.abs(MathHelper.subtractAngles(yaw, other.yaw)) < 3.0f
                    && Objects.equals(l2Items, other.l2Items)
                    && Objects.equals(l3Items, other.l3Items)
                    && Objects.equals(l4Items, other.l4Items)
                    && Objects.equals(cardTitle, other.cardTitle)
                    && Objects.equals(cardLines, other.cardLines)
                    && Objects.equals(dialogTitle, other.dialogTitle)
                    && Objects.equals(dialogBody, other.dialogBody);
        }
    }

    /** Safely trims encoded strings without corrupting the `@k:key\u001Efallback` marker. */
    private static String clipEncoded(String s, int maxLen) {
        if (s == null || s.isEmpty()) return "";
        if (s.length() <= maxLen) return s;
        if (s.startsWith(KEY_PREFIX)) {
            int sep = s.indexOf(FALLBACK_SEP);
            if (sep > 0 && sep + 1 < maxLen) {
                return s.substring(0, maxLen);
            }
            if (sep > 0) {
                String fallback = s.substring(sep + 1);
                return fallback.length() <= maxLen ? fallback : fallback.substring(0, maxLen);
            }
        }
        return s.substring(0, maxLen);
    }

    private static List<RowEntry> sanitizeRows(List<RowEntry> raw, boolean stripText) {
        if (raw == null || raw.isEmpty()) return List.of();
        int n = Math.min(raw.size(), MAX_ROWS);
        List<RowEntry> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            RowEntry e = raw.get(i);
            out.add(e != null ? e.sanitized(stripText) : new RowEntry("", "", 0, 0));
        }
        return List.copyOf(out);
    }

    private static List<String> sanitizeLines(List<String> raw) {
        if (raw == null || raw.isEmpty()) return List.of();
        int n = Math.min(raw.size(), MAX_CARD_LINES);
        List<String> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            out.add(clipEncoded(raw.get(i), 96));
        }
        return List.copyOf(out);
    }

    private static void writeRows(PacketByteBuf buf, List<RowEntry> rows) {
        int n = Math.min(rows.size(), MAX_ROWS);
        buf.writeByte(n);
        for (int i = 0; i < n; i++) {
            RowEntry r = rows.get(i);
            buf.writeString(clipEncoded(r.label(), 96), 96);
            buf.writeString(clipEncoded(r.value(), 48), 48);
            buf.writeByte(MathHelper.clamp(r.iconId(), 0, MAX_ICON_ID));
            buf.writeByte(r.flags() & 0x0F);
        }
    }

    private static List<RowEntry> readRows(PacketByteBuf buf) {
        if (!buf.isReadable()) return List.of();
        int n = MathHelper.clamp(buf.readUnsignedByte(), 0, MAX_ROWS);
        if (n == 0) return List.of();
        List<RowEntry> list = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            String label = buf.readString(96);
            String value = buf.readString(48);
            int iconId = buf.isReadable() ? MathHelper.clamp(buf.readUnsignedByte(), 0, MAX_ICON_ID) : 0;
            int flags = buf.isReadable() ? (buf.readUnsignedByte() & 0x0F) : 0;
            list.add(new RowEntry(label, value, iconId, flags));
        }
        return List.copyOf(list);
    }

    private static void writeSnapshot(PacketByteBuf buf, MenuSnapshot raw) {
        MenuSnapshot s = raw != null ? raw.sanitized() : CLOSED;
        buf.writeBoolean(s.open);
        if (!s.open) return;
        buf.writeByte(s.activeCat);
        buf.writeByte(s.subDepth);
        buf.writeByte(s.selectedNode);
        buf.writeByte(s.dialogKind);
        buf.writeByte(s.l2Rows);
        buf.writeByte(s.l3Rows);
        buf.writeByte(s.l4Rows);
        buf.writeFloat(s.yaw);
        buf.writeBoolean(s.hideText);
        writeRows(buf, s.l2Items);
        writeRows(buf, s.l3Items);
        writeRows(buf, s.l4Items);
        buf.writeByte(s.l3ParentRow);
        buf.writeByte(s.l4ParentRow);
        buf.writeString(s.cardTitle, 64);
        int cl = Math.min(s.cardLines.size(), MAX_CARD_LINES);
        buf.writeByte(cl);
        for (int i = 0; i < cl; i++) {
            buf.writeString(clipEncoded(s.cardLines.get(i), 96), 96);
        }
        buf.writeString(s.dialogTitle, 64);
        buf.writeString(s.dialogBody, 144);
    }

    private static MenuSnapshot readSnapshot(PacketByteBuf buf) {
        boolean open = buf.readBoolean();
        if (!open) return CLOSED;
        int activeCat = buf.readByte();
        int subDepth = buf.readByte();
        int selectedNode = buf.readByte();
        int dialogKind = buf.readByte();
        int l2Rows = buf.readByte();
        int l3Rows = buf.readByte();
        int l4Rows = buf.readByte();
        float yaw = buf.readFloat();
        boolean hideText = buf.isReadable() && buf.readBoolean();

        List<RowEntry> l2Items = readRows(buf);
        List<RowEntry> l3Items = readRows(buf);
        List<RowEntry> l4Items = readRows(buf);
        int l3ParentRow = buf.isReadable() ? buf.readUnsignedByte() : 0;
        int l4ParentRow = buf.isReadable() ? buf.readUnsignedByte() : 0;
        String cardTitle = buf.isReadable() ? buf.readString(64) : "";
        List<String> cardLines = List.of();
        if (buf.isReadable()) {
            int cl = MathHelper.clamp(buf.readUnsignedByte(), 0, MAX_CARD_LINES);
            if (cl > 0) {
                List<String> tmp = new ArrayList<>(cl);
                for (int i = 0; i < cl; i++) {
                    tmp.add(buf.readString(96));
                }
                cardLines = List.copyOf(tmp);
            }
        }
        String dialogTitle = buf.isReadable() ? buf.readString(64) : "";
        String dialogBody = buf.isReadable() ? buf.readString(144) : "";

        return new MenuSnapshot(
                true, activeCat, subDepth, selectedNode, dialogKind, l2Rows, l3Rows, l4Rows, yaw, hideText,
                l2Items, l3Items, l4Items, l3ParentRow, l4ParentRow,
                cardTitle, cardLines, dialogTitle, dialogBody
        ).sanitized();
    }

    public record MenuStateC2SPayload(MenuSnapshot state) {
        public static final Identifier ID = new Identifier("saoui", "menu_state_c2s");

        public PacketByteBuf toBuf() {
            PacketByteBuf buf = PacketByteBufs.create();
            writeSnapshot(buf, state != null ? state : CLOSED);
            return buf;
        }

        public static MenuStateC2SPayload fromBuf(PacketByteBuf buf) {
            return new MenuStateC2SPayload(readSnapshot(buf));
        }
    }

    public record MenuStateS2CPayload(Map<UUID, MenuSnapshot> states) {
        public static final Identifier ID = new Identifier("saoui", "menu_state_s2c");

        public PacketByteBuf toBuf() {
            PacketByteBuf buf = PacketByteBufs.create();
            buf.writeVarInt(states.size());
            for (Map.Entry<UUID, MenuSnapshot> en : states.entrySet()) {
                buf.writeUuid(en.getKey());
                writeSnapshot(buf, en.getValue() != null ? en.getValue() : CLOSED);
            }
            return buf;
        }

        public static MenuStateS2CPayload fromBuf(PacketByteBuf buf) {
            int size = Math.min(buf.readVarInt(), 256);
            Map<UUID, MenuSnapshot> map = new HashMap<>(size);
            for (int i = 0; i < size; i++) {
                UUID id = buf.readUuid();
                MenuSnapshot snap = readSnapshot(buf);
                map.put(id, snap);
            }
            return new MenuStateS2CPayload(map);
        }
    }
}
