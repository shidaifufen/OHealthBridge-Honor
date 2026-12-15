package dev.ohealth.bridge.scene;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/** Small bounded protobuf codec for the watch scene protocol; unknown fields are skipped. */
final class SceneWire {
    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    SceneWire number(int field, long value) { varint(field << 3); varint(value); return this; }
    SceneWire text(int field, String value) { return bytes(field, value.getBytes(StandardCharsets.UTF_8)); }
    SceneWire bytes(int field, byte[] value) { varint((field << 3) | 2); varint(value.length); out.write(value, 0, value.length); return this; }
    byte[] build() { return out.toByteArray(); }
    private void varint(long n) { while ((n & ~127L) != 0) { out.write(((int)n & 127) | 128); n >>>= 7; } out.write((int)n); }
    static Map<Integer,Object> read(byte[] input) {
        if (input == null || input.length > 65536) throw new IllegalArgumentException("size");
        Map<Integer,Object> result = new HashMap<>(); int[] p = {0};
        while (p[0] < input.length) {
            long tag = v(input,p); int field = (int)(tag >>> 3), wire = (int)(tag & 7);
            if (field == 0) throw new IllegalArgumentException("field");
            if (wire == 0) result.put(field, v(input,p));
            else if (wire == 2) { long count = v(input,p); if (count < 0 || count > input.length - p[0]) throw new IllegalArgumentException("length");
                int n = (int)count; byte[] bytes = java.util.Arrays.copyOfRange(input,p[0],p[0]+n); p[0] += n; result.put(field,bytes); }
            else if (wire == 1 || wire == 5) { p[0] += wire == 1 ? 8 : 4; if (p[0] > input.length) throw new IllegalArgumentException("fixed"); }
            else throw new IllegalArgumentException("wire");
        }
        return result;
    }
    private static long v(byte[] data,int[] p) { long n=0; for(int i=0;i<10;i++) { if(p[0]>=data.length) throw new IllegalArgumentException("truncated"); int b=data[p[0]++]&255; if(i==9 && b>1) throw new IllegalArgumentException("overflow"); n|=(long)(b&127)<<(7*i); if(b<128)return n; } throw new IllegalArgumentException("varint"); }
    static int n(Map<Integer,Object> m,int f) { Object v=m.get(f); return v instanceof Long ? ((Long)v).intValue() : 0; }
    static byte[] b(Map<Integer,Object> m,int f) { Object v=m.get(f); return v instanceof byte[] ? (byte[])v : new byte[0]; }
    static String s(Map<Integer,Object> m,int f) { return new String(b(m,f),StandardCharsets.UTF_8); }
}
