package dev.ohealth.bridge.earbuds;

public final class EarbudCycleTest {
    private static int checks;

    public static void main(String[] args) {
        check(0, EarbudCycle.DEFAULT_MASK, 2);
        check(2, EarbudCycle.DEFAULT_MASK, 3);
        check(3, EarbudCycle.DEFAULT_MASK, 0);
        check(3, 0b1111, 1);
        check(1, 0b0101, 0);
        check(0, 0b1001, 3);
        check(2, EarbudCycle.DEFAULT_MASK & 0b0101, 0);
        check(0, EarbudCycle.DEFAULT_MASK & 0b0001, -1);
        check(-1, 0b1100, 2);
        check(3, 0, -1);
        System.out.println("EarbudCycle: " + checks + " checks passed");
    }

    private static void check(int selected, int available, int expected) {
        if (EarbudCycle.next(selected, available) != expected) {
            throw new AssertionError("selected=" + selected + " available=" + available + " expected=" + expected);
        }
        checks++;
    }
}
