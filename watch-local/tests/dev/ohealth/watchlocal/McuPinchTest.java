package dev.ohealth.watchlocal;

/** Checks the gesture_notify_t decoding used for notification-page pinch paging. */
public final class McuPinchTest {
    private static int checks;

    public static void main(String[] args) {
        same(0, McuPinch.result(null), "null payload");
        same(0, McuPinch.result(new byte[0]), "empty payload is result 0 (no gesture)");
        same(1, McuPinch.result(new byte[]{0x08, 0x01}), "pinch");
        same(2, McuPinch.result(new byte[]{0x08, 0x02}), "fist");
        same(300, McuPinch.result(new byte[]{0x08, (byte) 0xac, 0x02}), "multi-byte varint");
        same(5, McuPinch.result(new byte[]{0x10, 0x07, 0x08, 0x05}), "skips unknown varint field 2");
        same(0, McuPinch.result(new byte[]{0x0a, 0x01, 0x01}), "length-delimited field is rejected");
        same(0, McuPinch.result(new byte[]{0x08, (byte) 0xff, (byte) 0xff, (byte) 0xff, (byte) 0xff, (byte) 0xff, (byte) 0xff}),
                "overlong varint rejected");
        same(0, McuPinch.result(new byte[]{0x08, (byte)0x81}), "truncated pinch event does not dispatch");
        System.out.println("McuPinch: " + checks + " checks passed");
    }

    private static void same(int expected, int actual, String what) {
        if (expected != actual) throw new AssertionError(what + ": expected " + expected + " got " + actual);
        checks++;
    }
}
