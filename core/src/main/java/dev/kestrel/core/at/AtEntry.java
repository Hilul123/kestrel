package dev.kestrel.core.at;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * One access transformer line, e.g. {@code public-f net.minecraft.client.Minecraft fps} or
 * {@code public net.minecraft.world.level.Level m(I)V}.
 *
 * @param access  public, protected, default or private
 * @param finalChange "-f" (remove final), "+f" (add final) or "" (unchanged)
 * @param owner   internal class name (slashes)
 * @param member  field or method name, "*" for all fields, null for the class itself
 * @param desc    method descriptor, "" for "all methods" ({@code *()}), null for fields and classes
 */
public record AtEntry(String access, String finalChange, String owner, String member, String desc) {

    public enum Kind { CLASS, FIELD, METHOD }

    public Kind kind() {
        return member == null ? Kind.CLASS : desc == null ? Kind.FIELD : Kind.METHOD;
    }

    public boolean isConstructor() {
        return "<init>".equals(member);
    }

    /** Same target as {@code other} (class + member + descriptor). */
    public String target() {
        return owner + (member == null ? "" : "." + member + (desc == null ? "" : desc));
    }

    /** True if applying {@code this} leaves the target at least as open as {@code other} would. */
    public boolean covers(AtEntry other) {
        if (!target().equals(other.target())) return false;
        if (rank(access) < rank(other.access)) return false;
        return other.finalChange.isEmpty() || other.finalChange.equals(finalChange);
    }

    private static int rank(String access) {
        return switch (access) {
            case "public" -> 3;
            case "protected" -> 2;
            case "default" -> 1;
            default -> 0;
        };
    }

    @Override
    public String toString() {
        return access + finalChange + " " + target().replace('/', '.');
    }

    /** Parses an access transformer file; malformed lines are skipped. */
    public static List<AtEntry> parse(String text) {
        List<AtEntry> out = new ArrayList<>();
        for (String raw : text.split("\\R")) {
            int hash = raw.indexOf('#');
            String line = (hash >= 0 ? raw.substring(0, hash) : raw).trim();
            if (line.isEmpty()) continue;
            String[] parts = line.split("\\s+");
            if (parts.length < 2) continue;
            String mod = parts[0].toLowerCase(Locale.ROOT);
            String finalChange = "";
            if (mod.endsWith("-f") || mod.endsWith("+f")) {
                finalChange = mod.substring(mod.length() - 2);
                mod = mod.substring(0, mod.length() - 2);
            }
            if (!List.of("public", "protected", "default", "private").contains(mod)) continue;
            String owner = parts[1].replace('.', '/');
            if (parts.length == 2) {
                out.add(new AtEntry(mod, finalChange, owner, null, null));
                continue;
            }
            String m = parts[2];
            int paren = m.indexOf('(');
            if (paren < 0) {
                out.add(new AtEntry(mod, finalChange, owner, m, null));
            } else {
                String name = m.substring(0, paren);
                String desc = m.substring(paren);
                out.add(new AtEntry(mod, finalChange, owner, name, name.equals("*") ? "" : desc));
            }
        }
        return out;
    }
}
