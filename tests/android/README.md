# 本机验证

先构建主模块与伴随包，使用与目标应用一致的签名构建 instrumentation APK。签名信息通过 `OHEALTH_KEYSTORE`、`OHEALTH_KS_ALIAS`、`OHEALTH_KS_PASS` 配置，不把密钥或口令提交到仓库。

```sh
bash tests/android/build.sh
adb -s PHONE install -r build/android-check/check.apk
adb -s PHONE shell am instrument -w dev.ohealth.bridge.rendercheck/.RenderCheck

OHEALTH_ANDROID_CHECK=watch bash tests/android/build.sh
adb -s WATCH install -r build/android-watch-check/check.apk
adb -s WATCH shell am instrument -w dev.ohealth.watchlocal.routingcheck/.WatchRoutingCheck
```

手机检查所有耳机布局及实际桌面尺寸的 RemoteViews 还原与 apply，并刷新已有小组件。手表检查真实服务类的独立实例，不修改真实手势配置，并禁止测试实例发起页面跳转。

已加载的 `-dev` 模块可在无真实来电时运行完整模拟控制通路：

```sh
adb -s PHONE shell am instrument -w -e calls true dev.ohealth.bridge.rendercheck/.RenderCheck
```

模拟会短暂显示虚拟来电并自动清理，控制回调为模拟实现，不调用微信真实 VoIP 方法。验证接听／拒接传输回执、无效 ID 拒绝和结束后重复请求拒绝。不能据此宣称真实来电、音频与身体动作已验收。普通发布版本不应启用开发模拟入口。

手表端可用 `-e preview true` 检查来电人、无名称回退、接听和拒接控件、跨通话撤回及导航设置。手机端加 `-e watchButtons true` 后会等待在配对手表上操作两次模拟卡片，第一张点接听，第二张点拒接。

完成后卸载 `dev.ohealth.bridge.rendercheck` 与 `dev.ohealth.watchlocal.routingcheck`，再检查蓝牙监听和手表无障碍服务是否已重新绑定。

## 来电投递恢复回归

同签名开发模块已在微信进程加载，手机蓝牙伴随服务可用且没有真实来电时，可运行新增场景。

```sh
adb -s PHONE shell am instrument -w -e calls true -e deliveryTests true dev.ohealth.bridge.rendercheck/.RenderCheck
```

依次覆盖前台入口、模拟首条投递缺失后的备用路径、健康触发的一次性快照补取，并检查结束后迟到邀请无法恢复通话。日志中的投递确认与表端 `call_visible` 分别记录手机接收和手表窗口可见。真实身体动作、真实 VoIP 音频仍需单独实测。
