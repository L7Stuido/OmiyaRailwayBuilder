package cn.axiomroads.loft.core;

/** Virtual shape codes travel through Axiom's existing immutable undo record. */
public record LoftOptions(boolean enabled, boolean roads, boolean halves) {
    public int encodeShape(int original) {
        return enabled && original == 2 ? 4 | (roads ? 8 : 0) | (halves ? 0 : 16) : original;
    }
    public static LoftOptions decodeShape(int shape) {
        boolean enabled = shape >= 4 && (shape & ~24) == 4;
        return new LoftOptions(enabled, enabled && (shape & 8) != 0, (shape & 16) == 0);
    }
}
