# 吃药提醒 APK

给老人用的吃药提醒：大字、大按钮。

功能：
- 每种药可加多个吃药时间（几点几分），每天重复或只在指定某一天
- 到点：全屏大字界面（锁屏亮屏）+ 铃声 + 语音播报 + 闪光灯闪烁 + 震动，循环直到点「我已吃药」/「10分钟后再提醒」，最长响5分钟
- 自定义语音：改播报文字（TTS朗读）、录家人声音、或选录音文件；录音优先
- 每种药可单独开关语音/铃声/闪光/震动；记录上次已吃时间
- 开机自动恢复闹钟

构建：bash build.sh（JDK17 在 ~/workspace/jdk17，SDK 在 ~/Android/Sdk）
产物：~/workspace/your_files/吃药提醒.apk，包名 com.nih.medicinereminder，minSdk23 targetSdk34

v1.1 (2026-12-12)：系统 TTS 在用户手机上不好使，改为内置离线语音模型
sherpa-onnx v1.13.6 + piper zh_CN-xiao_ya-medium-int8（小雅女声），
模型在 assets/tts/，native 库在 jniLibs/(arm64-v8a + armeabi-v7a)，
Java 接口在 src/com/k2fsa/sherpa/onnx/（字段/签名与官方 Kotlin API 一致）。
BuiltinVoice 循环播报，失败降级系统 TTS；家人录音仍优先。APK 35MB。
模型已用桌面版 sherpa-onnx-offline-tts 验证可合成中文（4.72s 样音）。

v1.2 (2026-12-12)：用户要求 APK 控制在 1M 左右。去掉内置模型打包，
改为在线合成语音+本地缓存(OnlineVoice，百度语音接口，谷歌兜底)：
保存/打开应用时预下载缓存，到点离线播缓存；没缓存又没网时播
res/raw/voice_default.mp3 内置兜底句。APK 约 90KB。
assets/tts 与 jniLibs 仍在工程目录备查，不进 APK；sherpa Java 接口
备份在 tts/backup-src/。

v1.3 (2026-12-13)：提醒大字显示/通知标题跟随自定义语音文字；
修复到点不提醒——改用 setAlarmClock 系统闹钟级触发(不需要精确闹钟
权限、不被 Doze 推迟)，加电池无限制引导、保存后提示下一次时间；
增加软件内更新(GitHub Releases AIGC66/medicine-reminder 优先，
version.json 兜底，每天自动查一次，首页可手动检查)。

v1.4 (2026-12-14)：时间选择改自定义时/分大按钮调节(分钟快捷
:00/:15/:30/:45)，默认跟随设备当前时间并实时显示设备时钟，
点已有时间可修改；修准点——整点90秒内重排不再把提醒推到明天
(立刻补响)，已触发记录防重复响。
同版追加：自动静默更新——后台每6小时+打开应用时检查 GitHub 新版，
自动下载并用 PackageInstaller 免确认安装(UPDATE_PACKAGES_WITHOUT_USER_ACTION)，
系统要求确认时弹通知点一下；首次手动装的版本可能需要确认一次，
之后由本应用更新的版本可免确认。

v1.5 (2026-12-14)：漏服再提醒+打卡记录。首次响后10分钟没点已吃
自动再响一次(第2次提醒)，再过15分钟没确认记漏服并弹通知；
点已吃记打卡并取消漏服链；首页打卡卡显示今天/最近7天已吃与
漏服次数和最近14条明细。测试提醒不打卡。
