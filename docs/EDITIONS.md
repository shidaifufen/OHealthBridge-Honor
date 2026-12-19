# 版本选择、安装位置与权限

当前开发源码为 `honor.60-dev` 与 `WatchLocalVoice 0.68-dev`。从 [GitHub Releases](https://github.com/shidaifufen/OHealthBridge-Honor/releases) 选择所需 APK，并核对该条目实际提供的构建。同一台设备只装一个手机版和至多一个伴随版。同类 APK 沿用包名及证书，同版本可用相同签名覆盖切换。不同分支的版本代号和证书须另行确认；卸载会清除应用数据。

从总版切到精简版时，原设置保留。荣耀转发精简版首次继承已保存的转发开关，之后在精简版修改的开关单独保存。切换后，在 LSPosed 复核所需作用域，并重开对应目标应用。手表仅开启已安装版本提供的无障碍服务；切回带手势或语音的版本后，如系统未恢复相应授权，可在无障碍设置重新开启。

## 手机端 LSPosed 模块

| 下载 | 功能与适用设备 | 作用域及条件 | 风险和回退 |
| --- | --- | --- | --- |
| `OHealthBridge-honor.60-dev.apk` 总版 | 继续使用原有能力，包括相机、闹钟、勿扰、音乐、耳机和分享适配 | Root、LSPosed。按功能选择模块内列出的作用域 | 系统和应用内部接口会随版本变化。只需某个功能可覆盖安装对应精简版并重载受影响进程 |
| `OHealthBridge-forwarding-<版本>.apk` 荣耀转发 | MagicOS 胶囊与高德／百度导航转发到已通过健康配对的 OPPO／一加表。荣耀设备中心显示手表电量和查找入口 | Root、LSPosed、OPPO 健康。作用域为健康、荣耀 SystemUI、荣耀设备中心及所用地图。导航双振可额外搭配两端伴随版 | 厂商接口变化可能导致转发或查找不可用。关闭对应开关并重开目标进程可恢复原行为。导航路线信息来自手机系统和地图，打开健康通知权限后，范围以用户配置为准 |
| `OHealthBridge-mijia-<版本>.apk` 米家适配 | 荣耀 YOYO 与设备中心操作已配置的米家设备。也可配合伴随版接收手表小布转接 | Root、LSPosed、已安装并登录原版米家直连。作用域为 YOYO、荣耀设备中心、米家直连；仅用手机时无需手表或伴随版 | 语音可能改变真实设备状态。先验证只读匹配，异常时停用对应作用域。需使用原应用授权的账号、家庭和设备；超时后先查看设备状态 |
| `OHealthBridge-combined-<版本>.apk` 组合版 | 荣耀转发与米家适配 | 两项所需作用域的并集，按需启用 | 同上两项。合并的设备中心入口共用同一套 Hook |

米家直连 APK 由原作者单独提供。「打开米家直连」会跳到手机上已安装的原应用；缺少应用时提示从原作者渠道获取，包名 `io.github.mangi.mijiadirect`。本项目只分发荣耀和手表适配。

当前完整版本包含微信来电接管。该功能建议手机使用完整主模块与完整伴随应用，手表使用具备语音和导航接收能力的伴随应用，配合手势时再启用表端手势能力。精简版与完整包共用包名，Release 未列出的精简构建可按下文自行构建。

## 伴随应用

| 下载 | 装在哪 | 功能、权限与限制 |
| --- | --- | --- |
| `WatchLocalVoice-gestures-0.68-dev.apk` | 手表 | 本地上／下翻腕、下甩、横晃、双指轻触、校准与免触屏。启用「手腕手势控制」无障碍和应用内总开关。无需手机端安装、Root 或蓝牙配对。主要验证型号为 Watch X3，其他表的双指事件和表盘路由取决于固件 |
| `WatchLocalVoice-voice-0.68-dev.apk` | 手机与手表 | 小布米家蓝牙转接。手机另装米家适配、组合版或总版，并安装原米家直连。需要蓝牙权限、两端配对和手表上的小布无障碍。锁屏控制只接受已认证手表的请求。无障碍读取小布前台结果以匹配指令 |
| `WatchLocalVoice-navigation-0.68-dev.apk` | 手机与手表 | 接收已配对设备的导航双振，遵循手表勿扰。手机另装荣耀转发、组合版或总版。需要蓝牙权限及配对，无需无障碍。手表可关闭「导航提醒」。服务运行时可能有持续通知 |
| `WatchLocalVoice-navigation-gestures-0.68-dev.apk` | 手表 | 导航振动与手势；手机安装导航或总版伴随应用 |
| `WatchLocalVoice-voice-gestures-0.68-dev.apk` | 手表 | 米家语音与手势；手机安装语音或总版伴随应用 |
| `WatchLocalVoice-voice-navigation-0.68-dev.apk` | 两端 | 米家语音与导航振动 |
| `WatchLocalVoice-0.68-dev.apk` | 两端 | 上述功能与无线安装地址同步 |

需要米家语音与导航时，手机伴随版也可使用语音与导航组合或总版。高频手势识别跟随屏幕可交互状态，低功耗恢复依赖表端固件事件和原生双指快捷入口。关闭无障碍可停止手势服务。音乐页的焦点确认仍可能同时触发固件原生切歌。

### 蓝牙首次设置

1. 先在系统中完成手机和手表的蓝牙绑定，并授权伴随应用使用附近设备。
2. 两端打开「蓝牙联动配对」。手机选已绑定手表并生成配对码，手表选已绑定手机并输入该码，两端保存。配对码只用于两端认证，请勿转发。
3. 从配对页返回。只用导航时，打开手表「导航提醒」，到手机 OPPO 健康的流体云页面选择导航震感并试振。使用米家时，开启手机蓝牙转接及手表小布无障碍，先说「米家，连接测试」。
4. 已有配对用户可直接同签名覆盖升级。换设备或需更换配对码时，两端一起更新；系统蓝牙绑定和应用联动配对是两个步骤。

耳机单装版在 [MagicToAirPods](https://github.com/shidaifufen/magic_to_Airpods/releases)。各种 AirPods 的模式选项以系统与耳机回报为准。

## 开发者构建

总版仍用原构建命令。用下列环境变量选择独立版，需要 Python 3.9+。不同版本使用同一签名，不能把开发签名与正式 APK 混装。

```sh
OHEALTH_EDITION=forwarding bash build.sh
OHEALTH_EDITION=mijia bash build.sh
OHEALTH_EDITION=combined bash build.sh
OHEALTH_EDITION=gestures bash watch-local/build.sh
OHEALTH_EDITION=voice bash watch-local/build.sh
OHEALTH_EDITION=navigation bash watch-local/build.sh
```

伴随组合版使用 `navigation-gestures`、`voice-gestures` 或 `voice-navigation`。普通精简包复用共享代码，通过构建时的清单、LSPosed 作用域和入口选择功能；手势单项包只编译手势源码。

## 验证状态

当前检查覆盖 3 个精简手机版和 6 个精简伴随版的包名、版本号、入口、作用域、服务和权限。完整组合有本机联调记录，精简构建的真机组合和全部覆盖切换需要继续验证。[当前状态与限制](RELEASE_STATUS.md)
