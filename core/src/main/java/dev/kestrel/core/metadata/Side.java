package dev.kestrel.core.metadata;

/** Which physical side a mod or dependency applies to, mirroring FML's dependency "side". */
public enum Side {
    CLIENT, SERVER, BOTH;

    public static Side parse(String s) {
        if (s == null) return BOTH;
        return switch (s.trim().toUpperCase()) {
            case "CLIENT" -> CLIENT;
            case "SERVER" -> SERVER;
            default -> BOTH;
        };
    }
}
