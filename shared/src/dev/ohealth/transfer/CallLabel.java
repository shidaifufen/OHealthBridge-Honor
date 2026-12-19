package dev.ohealth.transfer;

/** A display name from the invitation. Do not expose a raw WeChat ID or dial string. */
public final class CallLabel {
    public static final String DEFAULT = "微信通话";
    public static final String EXTRA = "call_display_name";

    public static String display(CharSequence value) {
        if (value == null) return DEFAULT;
        String text = value.toString().replaceAll("[\\p{Cc}\\u202A-\\u202E\\u2066-\\u2069]", "").trim();
        if (text.isEmpty() || text.matches("[\\s+0-9()\\-]+") || text.startsWith("wxid_")
                || text.endsWith("@chatroom") || text.equalsIgnoreCase("null") || text.equals("name")
                || text.matches("微信|微信(语音|视频)?来电|.*邀请你.*通话.*|WeChat")) return DEFAULT;
        int length = text.codePointCount(0, text.length());
        return length <= 40 ? text : text.substring(0, text.offsetByCodePoints(0, 40));
    }

    private CallLabel() {}
}
