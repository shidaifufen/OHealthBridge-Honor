package dev.ohealth.bridge.fluid;
public final class HonorCardFilterTest {
    private static int count;
    private static void check(boolean v, String label) { count++; if (!v) throw new AssertionError(label); }
    public static void main(String[] args) {
        check(HonorCardFilter.music("MediaCard", "unknown.player", ""), "native media capsule");
        check(HonorCardFilter.music("", "com.apple.android.music", ""), "Apple Music duplicate");
        check(HonorCardFilter.music("", "unknown", "music"), "media business");
        check(!HonorCardFilter.music("", "com.hihonor.assistant", "取餐"), "pickup retained");
        check(HonorCardFilter.placeholder("com.apple.android.music …", ""), "package-only ellipsis");
        check(HonorCardFilter.placeholder("com.foo.player", "音乐运行中"), "package plus playback");
        check(!HonorCardFilter.placeholder("喜茶", "8363"), "pickup retained");
        check(!HonorCardFilter.placeholder("com.foo.player", "下载完成：100首"), "useful detail retained");
        check(HonorCardFilter.bareDistance("↑ 2公里", ""), "screenshot distance omitted");
        check(HonorCardFilter.bareDistance("2公里", "直行"), "equivalent straight-only omitted");
        check(HonorCardFilter.bareDistance("2公里", "2公里"), "duplicated plain distance");
        check(!HonorCardFilter.bareDistance("1.8公里", "6分钟"), "ride ETA retained");
        check(!HonorCardFilter.bareDistance("200米后右转", ""), "turn retained");
        check(!HonorCardFilter.bareDistance("→ 200米", ""), "right-turn arrow retained");
        check(!HonorCardFilter.bareDistance("↖ 200米", ""), "diagonal-turn arrow retained");
        check(!HonorCardFilter.bareDistance("2公里", "沿中山路"), "road retained");
        check(!HonorCardFilter.bareDistance("距离上车点2公里", ""), "pickup context retained");
        check(!HonorCardFilter.bareDistance("", ""), "empty is not distance");
        check(!HonorCardFilter.bareDistance("2公里", "司机已到达"), "stage retained");
        check(HonorCardFilter.placeholder("生成失败", ""), "failed generation omitted");
        check(HonorCardFilter.placeholder("正在生成", "请稍候"), "temporary generation omitted");
        check(!HonorCardFilter.placeholder("下单失败", "订单未扣款"), "meaningful result retained");
        check(!HonorCardFilter.placeholder("生成失败", "公交线路不可用，请改乘其他线路"), "actionable explanation retained");
        System.out.println("HonorCardFilter: " + count + " passed");
    }
}
