package dev.ohealth.bridge.earbuds;

final class EarbudCycle {
    static final int DEFAULT_MASK = (1 << 0) | (1 << 2) | (1 << 3);
    static final int[] ORDER = {0, 2, 3, 1};

    static int next(int selected, int available) {
        int index = -1;
        for (int i = 0; i < ORDER.length; i++) if (ORDER[i] == selected) index = i;
        for (int offset = 1; offset <= ORDER.length; offset++) {
            int mode = ORDER[(index + offset) % ORDER.length];
            if (mode != selected && (available & (1 << mode)) != 0) return mode;
        }
        return -1;
    }

    private EarbudCycle() {}
}
