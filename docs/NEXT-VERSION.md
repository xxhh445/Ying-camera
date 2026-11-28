# 下版本改动计划（lin 2026-11-27 22:13，v1.3 之后）

目标版本：1.2.0 / versionCode 3（v1.3 是 1.1.0 / 2）。

**已建成并交付 2026-11-27 22:31**：APK 26,477,597 字节，package com.lin.filmcam，versionCode 3 / versionName 1.2.0，label 「影」。备份：docs/reference/backup-2026-11-27-before-v1.4/。

## 1. 修闪光灯 bug
- 现状：切换逻辑本身看着是对的（点按钮 OFF→ON→AUTO 循环，写入 `ImageCapture.flashMode`，图标/文字同步变）。
- 已发现一个真问题：**重启后闪光灯模式会被重置为 OFF**。`CamConfig.kt:850` 从偏好里恢复模式时 `imageCapture` 还是 null，写入没生效；之后 `1764` 行重建 `ImageCapture` 时 `flashMode` 的 getter 在 `imageCapture` 为 null 时返回默认值 OFF，等于把恢复的值丢了。
- **lin 确认的症状（2026-11-27 22:17）：按钮可以按，但闪光灯无法正常调用。**
- **修复（已做）**：`flashMode` 改成字段存（`flashModeValue`），不再从 `imageCapture` 上读；setter 更新字段 + 写偏好 + 应用到 live 的 `imageCapture`。这样模式在冷启动/重建时不再丢。另删了 setter 里调 `settingsDialog.updateFlashMode()` 的一行（设置里已无闪光灯项）。**注意：物理闪光灯是否真亮，只能在真机上验证。**

## 2. 设置简化（中文，lin 2026-11-27 22:17 定稿：倒计时不做）
- **已做**：settings.xml 只剩 4 行（水印 / 辅助线 / 保存位置信息 / 保留原始照片），顶栏图标组、视频、自拍补光、倒计时、对焦、手电、画幅、闪光、“更多设置”入口全去掉；SettingsDialog.kt 重写，只留 4 项的接线 + 对话框定位/滑入滑出逻辑；CamConfig/VideoCapturer 里对已删设置项的引用同步清理（videoQuality 的标题互转挪到 CamConfig 里；includeAudio/enableEIS 改读 commonPref；selfIlluminate 去掉 UI 同步；删了 reloadQualities/showOnlyRelevantSettings/updateFocusTimeout/torchToggle/updateFlashMode 的调用）。
- 4 项：
  1. **水印**：占位行，点一下提示“自定义水印将在后续版本推出”。
  2. **辅助线**：开关，开 = 三宫格，关 = 无（原来 4 档循环，简化成开关）。
  3. **保存位置信息**：开关（沿用 CamConfig.requireLocation，locToggle 改指新开关）。
  4. **保留原始照片**：开关（新功能：同时存一张没加影调的原片，`_original` 后缀；FilmController.keepOriginal + ImageSaver.saveOriginalPhoto，失败不影响成片）。
- 注意：CaptureActivity（拍完确认页）继承 MainActivity，用 activity_main.xml 里的 `retake_icon` 当重拍按钮——删 flip 圆环里的装饰图标时必须留着它，第一次打包就因此报错，已补回。

## 3. 去掉取景框顶部的“影”字
- **已做**：整个 `film_top_bar` 删掉（标题 + 两侧 48dp 留白），`film_camera_title` 字符串也删了。设置齿轮是代码定位浮在左上的，不受影响。

## 4. 翻转镜头按钮改位置 + 改样式
- **已做**：`flip_camera_circle` 从功能行移到 `three_buttons` 右下角（原来“胶片”二字的位置）；“胶片”按钮和 `film_button` 字符串删掉（底片入口还在参数行里，滚动功能没丢）。功能行现在只剩闪光灯 + 设置两个格子。
- 样式：新增两个矢量图标（Material person / landscape，Apache 2.0，暖白 #F5F1E8）：前置 = `ic_flip_front` 小人剪影，后置 = `ic_flip_rear` 风景山水剪影；`updateFilmFlipButton()` 按 `camConfig.lensFacing` 切换，在 initFilmUi 和点翻转后调用。圆环底图和 `flip_camera_icon_content` 的 id 都保留，MainActivity 的点按/旋转/重拍逻辑不动。
- 注意：`retake_icon` 必须留在圆环里（见第 2 条末尾）。

## 5. 预览框右下角的时间水印去掉 + 设置里留水印入口
- **已做（lin 2026-11-27 22:17：预览和照片里的都去掉，水印后面再做）**：预览里的 `film_date_stamp` 视图、长按开关、`updateFilmDateStampPreview()` 全删；成片里烤的日期戳也删了（FilmProcessor 的 `drawDateStamp`/`stampText`、process 的 `dateStampEnabled` 参数、ImageSaver/ImageCapturer/FilmController 里的日期戳接线、`KEY_DATE_STAMP` 全删）。设置里的“水印”占位行接替日期戳开关。
- 自定义水印（文字/位置/样式）下个版本再做。

## 待确认（lin 回复后开工）
- 闪光灯在真机上到底亮不亮（这次修的是模式丢失，物理闪光只能真机验证）。
- 3:4 取景框在 lin 手机上贴得正不正（v1.3 遗留问题，仍待确认）。
- 两张样片各是哪个相机拍的（v1.3 遗留问题，仍待确认）。

## 构建记录
- 第一次构建失败（2 个错）：SettingsDialog 里 `mScrollView`/`mScrollViewContent` 声明了没赋值（重写时漏了）；`retake_icon` 从圆环里删了，但 CaptureActivity（继承 MainActivity）要用它当重拍按钮。两处补回后 **BUILD SUCCESSFUL（41 秒）**。
- 构建时有几个警告：CamConfig 里几个 CameraX 扩展 API 的弃用警告（底包原有的，和本次改动无关）；SettingsDialog 里 3 个 `lateinit` 被认为多余（字段在 init 里赋值，警告而已，不影响）。

## 1.4.0 焦段裁切框（lin 2026-11-27 23:25 提出，已建成并交付 2026-11-27 23:31）- **需求**：预览采用全视野裁切框预览——预览始终显示传感器完整全部视野，不会整体放大；叠加半透明方框标记当前焦段对应的裁切成像区域。焦段不支持连续滑动，仅提供固定热门档位 24mm / 35mm / 50mm / 85mm；切换档位时仅裁切框大小变化，背景预览全景保持不变。按下快门，只输出方框内裁切后的图像，框外丢弃。
- **实现**：
  - FilmController：焦段状态（FOCAL_LENGTHS = 24/35/50/85，默认 24mm，持久化），cropFactor = 24 / 焦段（24mm = 1.0 全幅，35mm ≈ 0.686，50mm = 0.48，85mm ≈ 0.282），setFocalLength / cycleFocalLength。
  - CropFrameView（新文件，ui/CropFrameView.kt）：叠在 PreviewView 上面的浮层，框外半透明压暗（66 黑），框线暖白 2dp，框顶居中显示焦段标签（如 35mm）；24mm 时不画东西。框 = 中心对齐、宽高各 × cropFactor。
  - 档位行：取景器下方、参数行上方一排 24 / 35 / 50 / 85 四个可点档位，选中 = 全亮 + 琥珀下划线；点哪个框就缩到哪个。
  - 拍照裁切：ImageCapturer 把拍照瞬间的 cropFactor 传给 ImageSaver；ImageSaver 在 processExif 之后、烤片之前对成片做中心裁切（cropCenterJpeg，EXIF 抄回、方向原样保留、尺寸重写），再进烤片管线——所以暗角/颗粒按裁切后的成片算，中心对得上；保留原始照片时“原片”也是框内画面。裁切失败时不裁、不丢照片（只记日志）。
  - 注意：相机本身不做数码变焦（从不调 setZoomRatio），预览永远是全视野；裁切纯粹是 UI 框 + 拍后裁切。
- **版本**：1.4.0 / versionCode 5，APK 28,184,921 字节。备份：docs/reference/backup-2026-11-27-before-focal/。
- **待 lin 真机确认**：框的位置/大小跟成片裁切对不对得上（尤其 85mm 最小框），以及 24mm 默认档位合不合适。

## 1.5.0 t3mujinpack 真实胶卷 LUT + 两项 UI 改动（lin 2026-11-27 23:52 批准，**已建成并交付 2026-11-28 00:12**）

- **版本**：1.5.0 / versionCode 6，APK 28,824,465 字节，package com.lin.filmcam，label 「影」。备份：docs/reference/backup-2026-11-27-before-1.5/。下载链接（Muse 存储，2026-11-30 00:12 过期）：https://muse.ai/files/1345919348613407/1691168485850556/i9p4a30o3i72kjgynk9314fp/app-debug.apk
- **t3mujinpack LUT（8 台胶片机）**：把 t3mujinpack（MIT，Darktable 胶卷预设）的 HaldCLUT（1728×1728，144 级/通道）转成 25³ .cube，存在 `app/src/main/assets/luts/<id>.cube`（每份 ~328KB，共 8 份）。HaldCLUT 像素映射（实测 identity 标定出的，G 的粗细两部分别在 x/y 上，别搞反）：x = (g%12)*144 + r，y = b*12 + (g//12)；r/g/b 是 0..143 的档位。映射：FXN R→Fuji Pro 400H，FQS R→Fuji Superia 400，D FunS→Kodak Gold 200，DQS→Agfa Vista 200，S 67→Kodak Portra 400，Classic U→Kodak Ektar 100，CPM35→Kodak Portra 160 NC，KV88→Fuji Pro 160C。**没有 CineStill 800T 的 HaldCLUT**（仓库 haldcluts/ 里没有，只有 .dtstyle），所以 NT16 暂无 LUT，仍走参数化；CCD R、GRD R、Inst C 也不是胶卷，仍走参数化。
- **管线接线**：FilmProfile 新增 `lutAsset: String?`（如 "luts/dfuns.cube"）；ImageSaver 用 appContext.assets 读 .cube、CubeLut.parse 解析、companion object 里 lutCache 缓存（失败返回 null，回落参数化，不崩）；FilmProcessor.process 新增 `lut: CubeLut?` 参数——有 LUT 时跳过档案的线性色调矩阵（wbGains/饱和/色温/对比/亮度）和逐通道曲线（LUT 里已经有了），只保留用户调的色温/曝光（LUT 之前）和颗粒/暗角/光晕/漏光（LUT 之后）；applyCurvesGrainVignette 里有 LUT 时用 CubeLut.sampleInto（复用 FloatArray(3)，不每像素分配）三线性采样代替曲线查表，并跳过 filmGrade/redHot/fadedBlack（颜色在 LUT 里，再叠会 double）。验证：中灰 (0.5,0.5,0.5) 在各 LUT 下输出正常灰（Gold 200: 0.616,0.616,0.612 微暖微抬；Portra 160 NC 白点 0.89 偏软，符合 NC 特性）。
- **UI 改动（上面两项已做）**：(1) 选择行滑动 bug——删了 `film_selector_row` 的 `layout_gravity="center"`（只留 `gravity="center"` 做垂直居中），行从左边缘起排；(2) 删了功能行里的 `film_settings_button`（布局 + MainActivity 点击接线），只留左上角齿轮。功能行现在只剩闪光灯一个格子。
- **构建插曲**：第一次构建失败——我在 ImageSaver 里新加了一个 companion object（放 lutCache），而文件里已有 companion object（imageWriterExecutor 等），Kotlin 一个类只能有一个 companion object，导致 imageWriterExecutor 找不到。修法：把 lutCache 合并进已有的 companion object，删掉重复的。之后 BUILD SUCCESSFUL（47 秒）。
- **待 lin 真机确认**：8 台 LUT 相机的影调是不是比原来好（尤其 D FunS 的绿暗部、S 67 的粉、Inst C 不在 LUT 里所以没变）；选择行能不能从头滑到尾；功能行只剩闪光灯后排布正不正常。

## 1.5.1 清晰度 + 相机名水印（2026-11-28，待发）

### 清晰度问题（lin 2026-11-28 08:14 反馈：拍完的照片清晰度不好）
- 原因：① 12 台里只有 CCD R 有锐化（0.95），其余 11 台 sharpenAmount=0，等于没锐化；② CCD R / Inst C 的柔焦半径 2（5x5 盒式模糊）太糊，Inst C 有柔焦还没锐化抵消，是最糊的一台。JPEG 质量 95 没问题；长边 4096 下采样基本没触发（默认 1200 万像素约在 4096 上下），不是主因。
- 改法：11 台补轻微锐化 0.5（Inst C 0.6 抵柔焦），CCD R 保持 0.95；柔焦半径从 2 降到 1。

### 相机名水印（lin 2026-11-28 08:21 要求，测试期用）
- 设置里的「水印」从占位改成真开关，默认开。开 = 成片右下角打当前胶片机名字「代号 · 影调」（如 FXN R · 富士暖调），影调为空时只打代号；关 = 不打。
- 实现：FilmController.watermarkEnabled（KEY_WATERMARK，默认 true）+ setWatermark；settings.xml 水印行改成 MaterialSwitch（film_watermark_switch）；SettingsDialog 绑定开关；ImageCapturer 拍照瞬间锁定传给 ImageSaver（filmWatermarkEnabled）；ImageSaver.applyFilm 组装水印文案传给 FilmProcessor.process(watermarkText)；FilmProcessor 最后一步（锐化之后）drawWatermark：等宽字体、暖白 #F5F1E8、alpha 230、字号 长边/60、边距 长边*0.02、带阴影，亮底暗底都可读。已删的 film_settings_watermark_soon / _toast 两个无用字符串已清理。
- 注意：水印只打在烤好的成片上，预览里不显示；保留原始照片（_original）那张不打水印。

### 构建
- versionCode 7 / versionName 1.5.1，APK 29,602,498 字节，label「影」。aapt 验证：8 个 LUT 在，film_watermark_switch 在，dex 含 watermark 代码。
- 备份：docs/reference/backup-2026-11-28-before-1.5.1/（film/ 目录，锐化改动前）。
- 待 lin 确认发 1.5.1 链接（他 08:19 说先不发，还有其他改动；水印是其中一项）。

## 1.6.0 人像提亮 v1（2026-11-28，待发）

### 背景（lin 2026-11-28 08:44 反馈）
- D FunS 拍人像，脸太黑像“鬼”。原因是暗光 + 背光（亮门洞在后），相机按背景测光脸欠曝；
  D FunS（柯达金 200）暗部又压得深。lin 认为是算法问题：识别到人脸肯定要处理，
  相机很多时候都要拍人，要对人脸优化，并让去网上研究。

### 研究（2026-11-28）
- 报告：~/workspace/research_notes/face-portrait-optimization-android-20261128-0047/report.md
- 结论：ML Kit 人脸检测（bundled，本地离线免费）+ 脸部局部提亮（羽化椭圆遮罩，
  只提亮度不动颜色，暗部多提亮部不提，上限 +0.7 EV，LUT 之前做）+ 肤色保护
  （色相不动、LUT 在脸里打折）；没脸 = 不做任何事；神经重打光（DPR）不适合做第一版。
- 参考：aub-camera（GPL，只能看不能抄）、GPUPixel（Apache 2.0）、ML Kit quickstart。

### 实现（v1，只做“拍完提亮脸”，预览测光以后再做）
- 依赖：com.google.mlkit:face-detection:16.1.7（bundled），gradle/libs.versions.toml +
  app/build.gradle.kts。gradle/verification-metadata.xml 用
  `--write-verification-metadata sha256` 重新生成过（新依赖要登记校验信息）。
- 新文件 app/src/main/java/com/lin/filmcam/film/FaceBrighten.kt：
  - detect(bitmap)：缩小到 1024px 长边跑 ML Kit（ACCURATE + LANDMARK_ALL，
    minFaceSize 0.15，最多 3 张脸，按面积排），框换算回原图坐标；
    自适应提亮量 =（背景亮度 - 脸亮度）/ 背景亮度，上限 0.7 EV，脸不比背景暗 = 0；
    失败/超时（3 秒）/没脸 = 返回 null。
  - buildMask：低分辨率羽化椭圆遮罩（MASK_W=256），中心在脸框中心往上挪 5%，
    半径比框略大（0.62/0.68），smoothstep 从 55% 半径渐隐到 100%，多张脸取最大。
  - sampleMask：双线性采样，烤片逐像素循环里用。
- FilmProcessor.process 新增 faceMask/faceMaskW/faceMaskH/faceLiftEv 参数，
  在 applyCurvesGrainVignette 里 LUT/曲线之前做提亮：gain = 1 + (2^EV - 1) * mask *
  shadowW，shadowW = 亮度 ≤0.25 全提、≥0.85 不提；R/G/B 同乘（不偏色），钳到 0..255。
- ImageSaver.applyFilm：转正后、烤片前调 FaceBrighten.detect（开 = 才检测），
  把 mask/liftEv 传给 process；ImageCapturer 拍照瞬间锁定 filmFaceBrightenEnabled。
- FilmController.faceBrightenEnabled（KEY_FACE_BRIGHTEN，默认 true）+ setFaceBrighten；
  设置里新增「人像提亮」开关行（默认开），5 项设置了。
- APK 体积：ML Kit bundled 模型带 4 套 ABI 的 .so，不裁会从 28MB 胀到 65MB；
  defaultConfig 加了 ndk abiFilters 只留 arm64-v8a（lin 的小米 15 Pro 是 arm64），
  压到 41.2MB。注意：armv7 老机器装不了这个包，以后要发正式版再考虑分 ABI。
- 肤色保护（LUT 在脸里打折 / 色相钳制）v1 没做，只做了提亮不偏色；如果 D FunS
  这类高饱和卷还是把皮肤推得太红/太绿，再加。

### 构建
- versionCode 8 / versionName 1.6.0，APK 43,235,968 字节，label「影」。aapt 验证：
  lib/arm64-v8a/libface_detector_v2_jni.so 在，armeabi-v7a 的已裁掉。
- 构建插曲：第一次编失败在依赖校验（新库没登记），用 --write-verification-metadata
  sha256 重新生成后通过；第二次失败是 FaceBrighten.kt 漏了 kotlin.math.roundToInt
  的 import，补上后通过。
- 备份：docs/reference/backup-2026-11-28-before-1.6/（film/ + ImageSaver/ImageCapturer/
  SettingsDialog/settings.xml）。

## 1.7.0 新增 LEICA / HASSELBLAD 两台（2026-11-28 上午）

### 背景
- lin 2026-11-28 09:18：再加两款影调，徕卡和哈苏；图标用品牌图标卡通化；先去找影调数据。
- 专项调研（deep research）：`~/workspace/research_notes/leica-hasselblad-tone-data-20261128-0118/report.md`
  - 徕卡（现代 M11/Q3/SL3）：性格派——浓、饱和、高反差、深黑场、整体偏暗半档到一档
    （保高光）、M11 一代带品红倾向、暖高光配冷阴影、红色冲、肤色暖自然；
    “徕卡味/立体感”主要是镜头的微反差和柔光，不是颜色参数。
  - 哈苏 HNCS：准确派——中性准确、饱和克制、对比适中、阴影开阔有细节、肤色逼真、
    无分调、保留一点自然暗角；HNCS 是跟白平衡走的渲染流程（illuminant 矩阵 →
    色度 LUT → 胶片曲线），单个静态 LUT 无法完整复现，本版是日光平衡下的参数化近似。
  - 两家官方都不公开数值曲线；报告 §3 的参数是研究者按文字描述翻译的参考值，
    不是实测数据，实拍后微调。没有免费的官方 LUT；开源里最接近的是 LookLite
    （MIT）和 V-Log-Alchemy（Apache-2.0），但 LUT 来源未注明，只参考、不直接用。
- lin 09:25 确认：按这个参数加进去打包一版。

### 实现（FilmLooks.kt，全部参数化，无 LUT）
- LEICA（id `leica`，代号 LEICA，影调“德味浓郁”）：wbGains 1.03/1.00/1.02（品红倾向），
  饱和 1.08，对比 1.12，亮度 -0.06，色温 +0.08；逐通道曲线做交叉色调：
  curveGamma (1.08, 1.02, 0.96) + curveMid (0.48, 0.50, 0.52)——R 陡峭暗部沉、
  B 平缓暗部冷、R 高光暖、B 高光少蓝；blackLift 0（深黑场），whiteScale 0.98，
  redHot 0.05，高光膝点 0.80 / 斜率 0.55（柔和肩部）；锐化 0.65（微反差稍强），
  光晕 0.20 + 暖 0.7（轻柔光暗示），颗粒 0.5/0.04，暗角 0.15。
- HASSELBLAD（id `hasselblad`，代号 HASSELBLAD，影调“自然真实”）：wbGains 1/1/1，
  饱和 0.98，对比 1.03，亮度 0，色温 0；曲线全 1.0/0.50（无分调）；blackLift 0.01，
  whiteScale 1.0，高光膝点 0.88 / 斜率 0.7（极柔和）；锐化 0.5，光晕 0，
  颗粒 0.3/0.03（极细），暗角 0.25（保留自然暗角，不抹平）。
- 选择器顺序：12 台之后追加 LEICA、HASSELBLAD（共 14 台）；卡片自动多两张，
  水印会显示“LEICA · 德味浓郁”/“HASSELBLAD · 自然真实”。

### 图标（简化的通用标记，不是品牌标志原样）
- 原计划：图片生成画徕卡红点（#E20612 + 白色手写体）和哈苏字标卡通图；
  两次生成都被内容检查拦下（integrity_check_failed），按规则不再重试、
  不换路绕过。改用 PIL 代码画的简化标记：
  - `camera_leica.png`：512px 透明底，纯色红圆盘 #E20612（无文字）。
  - `camera_hasselblad.png`：512px 透明底，暖白细方框 + 粗衬线体 H
    （DejaVu Serif Bold，字号 290）。
  - 两张都在 `app/src/main/res/drawable-nodpi/`，另存参考件在 `reference/cameras/`。
  - 注意：卡片上仍有代号文字（LEICA / HASSELBLAD），识别没问题；如果 lin 想要
    原样字标，可以他发参考图再改，或接受这个简化版。
- 备份：docs/reference/backup-2026-11-28-before-1.7/（FilmLooks.kt + build.gradle.kts）。

### 构建
- versionCode 9 / versionName 1.7.0，APK 43,242,789 字节，label「影」。aapt 验证：
  camera_leica.png、camera_hasselblad.png 都在包里，camera_*.png 共 14 张。
- 构建一次通过（24 秒），无报错。

### 图标更换（已备好，下次构建生效）
- lin 2026-11-28 09:39 发来两张品牌 logo 原图（哈苏 H + 字标、徕卡红点），
  让下次更新时把两台的图标换成这两个。
- 抠图（PIL，2026-11-28 09:41）：
  - 哈苏（`workspace/user/files/22117_1_lu2r.jpg`，1528×1080）：先涂白左下角、
    裁掉底部，把“百度百科”水印整个去掉；再按白底抠成透明；最后黑字反成暖白
    #F5F1E8——因为选择器卡片背景是透明的、衬着近黑 UI，黑色字标会直接隐身。
    成品 `reference/cameras/hasselblad-logo-cutout.png`（512×384）。
  - 徕卡（`workspace/user/files/22118_2_c0kr.png`，1200×1200）：不能直接抠白底，
    否则红圆盘里的白色手写体会被一起抠掉；用的泛洪填充，只抠掉和边框连通的
    白底，圆盘里的白字完整保留。成品 `reference/cameras/leica-logo-cutout.png`
    （512×512），红色保持原图。
- 两张成品已覆盖 `app/src/main/res/drawable-nodpi/camera_leica.png` /
  `camera_hasselblad.png`，下次构建自动生效，不用改代码。
  简化版标记（红圆盘 / 方框 H）还留在 `reference/cameras/leica-icon.png` /
  `hasselblad-icon.png` 做备用。
- 注意：这次只换了图标文件，没有重新打包（lin 说下次更新再换）。

## 1.8.0 逐像素循环多线程 + LEICA/HASSELBLAD 真实 logo 图标（2026-11-28，**已建成并交付 2026-11-28 10:05**）

### 背景
- lin 2026-11-28 09:32 问拍完处理要好几秒是什么原因；解释后他先说“先不用，
  保持画质”（09:35），随后 09:51 听完多线程方案的详细说明、09:53 问了功耗问题，
  09:55 决定：“那你优化一下，下个版本一起打包”。
- 本版同时包含上次已备好的两件事：真实品牌 logo 图标（1.7.0 节末的“图标更换”）、
  多线程优化。

### 多线程方案（FilmProcessor.kt，唯一改动的文件）
- 线程模型：项目里没有协程依赖（grep 确认无 kotlinx.coroutines），也不想为这一个
  优化新加依赖（新依赖会触发 gradle verification-metadata 再生成，1.6.0 时吃过亏），
  所以用纯 `java.util.concurrent`：共享静态 `Executors.newFixedThreadPool(4)`，
  守护线程，随进程结束；`invokeAll` + `Future.get()` 等全部完成、异常原样抛出
  （ImageSaver.applyFilm 会捕获并回退到原图，不丢照片）。
- 线程数 4 个（不是 8）：小米 15 Pro 是 8 核，8 线程全开更快但峰值功耗高；4 个是
  速度和功耗的折中（主循环约 2.5–3.5 倍）。想再快把 PARALLEL_WORKERS 改成
  `Runtime.getRuntime().availableProcessors()` 即可。
- 并行的 5 处（都按行切带，每带一个局部函数 + runParallel）：
  1. 主遍历 `applyCurvesGrainVignette` → `processBand`（条带 256 行）；
  2. USM 减法 `unsharpMask` → `subtractBand`；
  3. 盒式模糊横向 `boxBlurBitmap` → `blurRowsBand`（每行独立，chunk 64 行）；
  4. 盒式模糊纵向 → `blurColsBand`（带 halo，读重叠区只读）；
  5. 紫边 `applyPurpleFringe` → `fringeBand`。
- 画质逐字节一致的保证：
  - 每个区间用自己的 strip/lutOut，只写自己的行；颗粒是 valueNoise(x, y, seed)，
    同一像素谁算结果都一样；曲线/LUT/暗角/人脸遮罩都是只读参数。
  - 掩码（光晕/紫边）按 y/4 对齐、区间按 256 行条带对齐，掩码行分属不同区间、
    区间内顺序不变，所以“最后一格胜出 / 取最大”的行为和单线程完全一样。
  - `bmp.getPixels` / `setPixels` 按不重叠的行区间并发调用（native 层每次调用
    各自加锁，只拷自己的行），是已知安全的做法——但仍需真机验证。
  - 人脸检测、JPEG 编解码、EXIF、写文件仍是串行的，所以总耗时不会降到零；
    预期整张从几秒降到 1.5–2 秒左右（结构估算，未实测）。
- 辅助函数：`splitBands(totalRows, chunkRows, workerCount)`（按整 chunk 切带）、
  `runParallel(tasks)`（单带直接跑，多带 invokeAll）。
- 备份：docs/reference/backup-2026-11-28-before-1.8/（FilmProcessor.kt + build.gradle.kts）。

### 构建
- versionCode 10 / versionName 1.8.0，APK 43,390,685 字节（~41.4 MB），label「影」。
  BUILD SUCCESSFUL（1m 47s）。aapt 验证：package/version 正确；8 个 LUT 在包里；
  camera_leica.png / camera_hasselblad.png 在包里且字节数和抠图成品完全一致
  （97,185 / 40,550），即真实 logo 已生效。
- 下载链接（Muse 存储，2026-11-30 10:13 北京过期）：
  https://muse.ai/files/1345919348613407/1173581161896963/e8qcxv1r09r0df0s070th98j/app-debug.apk

### 待 lin 真机确认
- 处理速度：同样一张照片，1.7.0 和 1.8.0 各拍一次对比耗时。
- 画质一致：同一场景同一相机各拍一张，对比 1.7.0 的照片有没有任何差别
  （理论上逐字节一致，重点看颗粒、光晕、紫边有没有异常）。
- LEICA / HASSELBLAD 选择器图标是否已变成真实 logo（红点 / H + 字标）。

## 1.8.1 裁切焦段 50MP 全像素再裁（lin 2026-11-28 10:27 提出，10:32 选定方案，**已建成并交付 2026-11-28 ~10:48**）

- **问题**：切到 35/50/85mm 后清晰度很差。原因是纯裁切：照片本身 12.5MP（长边 4096），85mm 只留中间 28% 边长 = 8% 像素 ≈ 100 万像素，放大满屏当然糊；50mm 剩 290 万，35mm 剩 590 万。再加裁完多一次 JPEG 编解码，又丢一点。
- **方案（lin 选的）**：50MP 全像素拍再裁。不改预览（仍是全视野 + 框），只改拍摄和裁切。
- **实现**：
  - **CamConfig.kt**：ImageCapture 的 ResolutionSelector 上，`selectHighestResolution || isFocalCropped()` 时加 `PREFER_HIGHER_RESOLUTION_OVER_CAPTURE_RATE`——裁切焦段时 CameraX 用设备支持的最高分辨率拍（小米 15 Pro 主摄应为 50MP 8192×6144）；24mm 不变（默认 12.5MP，速度不受影响）。`isFocalCropped()` 直接读持久化的焦段（FilmController 新增 `isCroppedPersisted(context)`，读 `film_prefs` 的 `focal_length_mm`），不依赖 filmController 实例——相机首次绑定时它可能还没初始化，但持久化的值永远是最新的。如果设备不支持 50MP，CameraX 自动回落到次高分辨率，不会报错。
  - **MainActivity.kt**：焦段档位点击时，24mm ↔ 裁切焦段之间切换才 `camConfig.startCamera(forced = true)` 重新绑定一次相机（预览闪一下）；35/50/85 之间切不用重绑。
  - **ImageSaver.kt**：`cropCenterJpeg`（整张解码 → 裁切 → 再编码 JPEG）删掉，换成 `cropCenterRegion`——`BitmapRegionDecoder` 只解码框内区域（全分辨率），50MP 原图整张解码要 200MB+ 内存，区域解码只占框内那份；同时省掉原来“解码→裁切→再编码 JPEG→烤片时又解码”的一次多余编解码。裁切后的位图直接进烤片管线。输出长边封顶 4096（`inSampleSize` 2 的幂）：35mm 的框本身就超过 4096，采样后约 2816×2112（5.9MP，和原来一样——它本来就不糊）；50mm 约 3932×2949（11.6MP，原来 2.9MP）；85mm 约 2304×1728（4MP，原来 1MP）。中心裁切与方向无关（对称），直接按存储尺寸算中心矩形，方向交给 `rotateIfNeeded` 转正。
  - **ImageSaver.kt**：新增 `encodeBitmapWithExif`（位图 → JPEG + 抄 EXIF，方向归 1，尺寸按位图重写），供裁切后的原片（keepOriginal）和烤片后的成片共用；`applyFilm` 加 `predecodedBitmap / predecodedExif / sharpenBoost` 参数，裁切时跳过 JPEG 解码。`saveImageInner` 里原片先留一份（裁切时是裁切位图重编码的 JPEG），成片当前值先设为原片（烤片失败回退到它；没选胶片机时它就是成片）。
  - **FilmProcessor.kt**：`process()` 加 `sharpenBoost: Float = 1f`，USM 用量 `sharpenAmount * sharpenBoost`。ImageSaver 按裁切比例传 `1 + (1 - cropFactor) * 0.5`（85mm 1.36x，50mm 1.26x，35mm 1.16x，24mm 1.0x）。
  - **日志**：每张照片记一笔 `capture <w>x<h>, cropFactor=<f>`（Log.d，ImageSaver），用来确认 50MP 有没有真的用上。
  - 颗粒不随裁切缩放（这次没做）：裁切后颗粒相对变粗一点，待 lin 反馈后再决定要不要按 cropFactor 缩 grainCell。
- **版本**：versionCode 10→**11**，versionName "1.8.0"→**"1.8.1"**。APK **43,390,685 字节**，package com.lin.filmcam，label 「影」。备份：`docs/reference/backup-2026-11-28-before-1.8.1/`。
- **待 lin 真机确认**：
  - 85mm 同一场景各拍一张（1.8.0 vs 1.8.1），清晰度是不是明显好了。
  - 相册里看成片像素尺寸：85mm 应为约 2304×1728（50MP 生效），如果还是约 1156×867，说明 CameraX 在这台机上没给 50MP——那就改用按快门时变焦拍的方案（备选）。
  - 切 24mm ↔ 35mm 时预览闪一下是否可接受；35/50/85 之间切不闪。
  - 24mm 拍照速度、画质和之前一样（没动这条路）。

## 1.9.0 NT16 换上 spektrafilm 真实 800T LUT（lin 2026-11-28 11:15 批准，**已建成并交付 2026-11-28 ~11:33**）

- **背景**：lin 让浏览 spektrafilm 项目（andreavolpato/spektrafilm，GPLv3 光谱胶片模拟源头）。浏览结论：引擎代码不能抄，但它的 LUT 烤制工具（`spektrafilm-lut`）能把光谱模拟烤成 .cube——正好补 NT16 的缺：t3mujinpack 里没有 CineStill 800T 的 HaldCLUT（只有 .dtstyle），NT16 一直是参数化的。
- **关键发现**：spektrafilm 没有单独的 CineStill 800T 档案——因为 **CineStill 800T 本质就是 Kodak Vision3 500T 电影胶片去掉防光晕层（remjet）后按 800 度拍**。档案库里有 `kodak_vision3_500t`（钨丝灯平衡，reference_illuminant = T，电影负片，anti-halation = strong）。所以烤的是 Vision3 500T = 800T 的同款乳剂；红光晕靠我们自己的 halation 参数（NT16 本来就有 halationStrength 0.35）来补，LUT 只管颜色。
- **烤制**：Python 3.13（uv 装的，`requires-python = ~=3.13`，系统只有 3.12 不满足）+ `uv pip install -e .`（napari/PySide6 等很重，装了 ~10 分钟，缓存 1.6G）。命令：
  `spektrafilm-lut build --film kodak_vision3_500t --print kodak_2383 --input srgb --output srgb --topology 1lut --resolution 33`
  11 秒烤完，`app/src/main/assets/luts/nt16.cube`（33³，1,393,894 字节）。CubeLut.parse 原生支持 33³ + DOMAIN 0..1，无需转换。
- **选了 2383 而不是 Portra Endura**：两个印片都烤了并逐点对比。Endura：黑场抬到 0.047（偏冷）、中灰 0.5→0.727 偏冷、反差范围 0.80；2383（Vision3 500T 的原生 target_print，电影印片）：**黑场是真黑 0.003、反差范围 0.867、中灰 0.753 偏暖**。NT16 是「深蓝暗部 + 炽橙高光、高反差」，2383 的深黑 + 暖调更符合；蓝天测试两者都保蓝（2383：0.25,0.35,0.55 → 0.466,0.6,0.751）。两个 LUT 都会把中灰提亮约 +0.23（印片阶段的特性，不是 bug），肤色都合理（0.80,0.60,0.50 → 0.87,0.778,0.66）。
- **协议**：LUT 文件头自带版权 + CC BY-SA 4.0（spektrafilm 的 LUT/档案明确不用 GPLv3，作者说 GPL 不适合 LUT，见 bundle 里的 SPEKTRAFILM_LICENSE.txt）。我们是免费应用、不转售，文件原样捆绑 + 保留文件头署名即合规。引擎代码一律没碰。
- **接线**：FilmLooks.kt NT16 加 `lutAsset = "luts/nt16.cube"`；有 LUT 时参数化的色调（wbGains/饱和/对比/曲线）自动跳过，颗粒/暗角/光晕/锐化保留。9 台有 LUT 了（原来 8 台 + NT16），剩下 CCD R / GRD R / Inst C / LEICA / HASSELBLAD 仍为参数化。
- **版本**：versionCode 11→**12**，versionName "1.8.1"→**"1.9.0"**。备份：`docs/reference/backup-2026-11-28-before-1.9/`。
- **待 lin 真机确认**：NT16 拍蓝调时刻/夜景——是不是比原来参数化的更像 800T（暗部够不够深、橙色灯光够不够炽、中灰会不会太亮）。如果嫌太亮，可以用 `--stops-above-gray` 重烤一版压暗；如果嫌不够“电影感”，可换回 Endura 印片版（文件在 `reference/spektrafilm/build/lut_bundles/` 里，两个都在）。

## 1.9.1 质感第一周：颗粒重写 + FQS R 换 spektrafilm Superia LUT（lin 2026-11-28 12:29 批准，**已建成并交付 2026-11-28 ~12:40**）

- **背景**：lin 觉得十几台的质感都不好。深度调研（`~/workspace/research_notes/film-emulation-texture-improvement-20261128-0421/report.md`）结论：最大头是颗粒——旧的是均匀两档值噪声，亮度权重是 0.35 底噪的抛物线（黑场/高光也有颗粒 = “数字脏点”）；其次缺微反差和逐图曝光；LUT 本身没问题但盖在手机已处理的 JPEG 上救不回细节。方案页 artifact slug `xiao-pian-zhi-gan-you-hua-fang-an`。
- **颗粒重写（FilmProcessor.kt，cinegrain 模型）**：(1) 亮度钟形权重 `grainLuminanceWeight(lum, rolloff)`——高斯钟形峰值 0.40，亮部一侧 r×0.35 紧收、暗部一侧宽，`shadow = min(pow(lum/0.4, 0.18), 1) * smoothstep(0, 0.03, lum)`（3% 以下亮度归零，不抬黑场）；ROLLOFF 由档案的 grainWeight 决定（MIDTONE 0.25，SHADOW 0.35）。峰值权重仍为 1，中间调颗粒强度不变，变的是两端。(2) 三档成团值噪声：细（cell）+ 中（2.3×）+ 粗（4×，约 8px 染料云），权重 1 / 0.5 / 0.4；各档不相关，均方根只比原来高约 6%，不用重调 grainAmp。(3) valueNoise 插值从 smoothstep（三 次）换成 smootherstep（五次），格点边缘更软。(4) 彩色颗粒同样按亮度钟形加权（以前只按暗部加权，深黑里全是彩色噪点）。颗粒仍是 luminance-dominant（R/G/B 同加一个 delta）。构建插曲：第一次构建失败，`pow(lum / peak, 0.18f)` 编译不过——Kotlin 里 `pow` 是扩展函数，要写成 `(lum / peak).pow(0.18f)`；`exp` 是顶层函数没问题。修后构建成功。
- **FQS R 换 spektrafilm Superia LUT**：spektrafilm 档案 `fujifilm_xtra_400` = Superia X-Tra 400（之前浏览时误以为没有，已纠正）；印片用它的原生 target_print `fujifilm_crystal_archive_typeii`（富士水晶彩色相纸，Superia 在冲印店实际用的纸）。`--stops-above-gray` 命令行参数在 spektrafilm-lut 0.3.4 里是**静默失效的 bug**（CLI 的 `_merge_cli_overrides` 查的是 `args.stops_above_midgray`，而 argparse 存的是 `args.stops_above_gray`，getattr 返回 None 就跳过了；bundle.json 仍记录 native 4.0）——改用 `--from spec-fqsr.toml`（`stops_above_midgray = 3.0`）才生效。曝光选择：native 4.0 中灰 0.5→0.811 太亮（印片特性，阴天会更闷）；3.0 挡（1.44 增益，比 native 暗 1 挡）中灰→0.636，接近旧 LUT 的 0.596；2.0 挡中灰→0.392 太暗。最终用 3.0：黑场 (0.026, 0.054, 0.067) 青绿抬起、肤色 (0.888, 0.716, 0.538)、绿叶 (0.41, 0.571, 0.159)、蓝天 (0.4, 0.686, 0.849)、白场 0.859 有真实肩部（旧 LUT 白场 1.0 无肩部）。文件 `app/src/main/assets/luts/fqsr.cube`（33³，1,396,714 字节，CC BY-SA 4.0 文件头保留），旧 t3mujinpack 版备份在 `docs/reference/backup-2026-11-28-before-1.9.1/fqsr.cube.t3mujinpack`。FilmLooks.kt FQS_R 的 lutAsset 注释已更新。
- **纠正（重要）**：给 lin 的消息里说的“补 Vista 200 / Pro 160C 两个 LUT”是错的——DQS 和 KV88 的 LUT 早在 1.5.0 就有了（`luts/dqs.cube` = Agfa Vista 200、`luts/kv88.cube` = Fuji Pro 160C，t3mujinpack 烤的），调研报告第 7 步是按错误的库存假设写的。1.9.1 的 LUT 部分实际做的是 FQS R 的 Superia 重烤（从手调预设换成光谱模拟）。5 台参数化的相机（CCD R / GRD R / Inst C / LEICA / HASSELBLAD）都没有对应的胶卷 LUT 来源，无法“补”。
- **版本**：versionCode 12→**13**，versionName "1.9.0"→**"1.9.1"**。APK **44,611,812 字节**（~42.5 MB），package com.lin.filmcam，label 「影」；aapt 验证 9 个 LUT 齐全，fqsr.cube 为新版 1,396,714 字节。备份：`docs/reference/backup-2026-11-28-before-1.9.1/`（FilmProcessor.kt / FilmLooks.kt / build.gradle.kts / fqsr.cube.t3mujinpack）。下载链接（Muse 存储，2026-11-30 12:39 到期）：https://muse.ai/files/1345919348613407/1342726674581948/18nx3ugu0uy0myhhx1xnrllk/app-debug.apk。
- **待 lin 真机确认**：(1) 颗粒是不是不像脏点了——草地/树叶/暗部/高光上看；中间调的颗粒感还在不在（太弱或太强都可以再调 grainAmp）；(2) FQS R 晴天拍一张，和 1.9.0 的同一场景比，颜色是不是更像 Superia（青绿暗部 + 暖高光还在不在，中灰亮度对不对）；(3) 阴天 FQS R 是不是还那么闷（这版没动曝光归位和微反差，那是第二周的事）。

## 1.9.2 Inst C 压暗修正（lin 2026-11-28 13:23 报过曝，13:26 批准，**已建成并交付 2026-11-28 ~13:29**）

- **问题**：lin 说拍立得（Inst C）“纯曝光，人脸都曝光了”。
- **诊断（算出来的，不是猜的）**：Inst C 是全场唯一色调矩阵正向提亮的相机——对比 0.85 + 亮度 +0.04 → 每个像素 +29（0–255）；徕卡是 -31，哈苏 -4。黑场抬升 0.08 也是全场最高（其他基本是 0）。而胶片曲线本身会把中灰 0.5 提到 0.74（五个参数化相机都这样），三层叠加后 0.65 亮度的人脸会被推到 0.835，正好过了光晕阈值 0.82，光晕 0.35 一糊，人脸就白了。人脸提亮不是主因——它有高光保护，亮皮肤基本不提。Python 模拟验证：旧版肤色 (0.80, 0.60, 0.50) → 亮度 0.829（过阈值，光晕触发）；0.65 灰 → 0.837（过阈值）。
- **改动（FilmLooks.kt INST_C）**：亮度 +0.04 → -0.02，对比 0.85 → 0.92（色调矩阵 +29 → +5），黑场抬升 0.08 → 0.04，光晕 0.35 → 0.22。柔焦 + 低颗粒保留（拍立得的味道）。模拟验证改后：肤色 → 亮度 0.794（阈值下，不触发光晕），0.65 灰 → 0.804（阈值下），和徕卡的同亮度值（0.808 / 0.791）基本一致；0.75 的真高光仍会触发光晕（0.851），但强度降到 0.22，更柔和。
- **版本**：versionCode 13→**14**，versionName "1.9.1"→**"1.9.2"**。APK **44,611,812 字节**（和 1.9.1 同大小，只改了参数，无新资源），package com.lin.filmcam，label 「影」。备份：`docs/reference/backup-2026-11-28-before-1.9.2/`（FilmLooks.kt / build.gradle.kts）。下载链接（Muse 存储，2026-11-30 13:28 到期）：https://muse.ai/files/1345919348613407/2226839188216941/fv99n9npuds1i1zoxc4tlpt5/app-debug.apk。
- **待 lin 真机确认**：Inst C 拍人像，人脸还曝不曝；肤色是不是自然；奶油感还在不在（如果觉得太“实”了、没那股拍立得的奶味，可以把黑场抬升往回加一点，比如 0.06）。

## 1.10.0 人像保护：六步全做（lin 2026-11-28 13:32 说 1.9.2 还是曝光、要所有滤镜都加人像保护并查优秀项目怎么做，13:38 批准“把这几步都做了”，**已建成并交付 2026-11-28 ~13:48**）

- **背景**：1.9.2 只调了 Inst C 一个档案的参数，lin 说还是曝光。结论：问题不在某台相机，在共享管线——胶片曲线把中灰 0.5 抬到 0.74，所有相机共用，人脸进去就被推到快裁掉的位置。调研报告（research_notes/face-portrait-protection-research-20261128-0533/report.md）：Pixel / iPhone / Lightroom / DaVinci 都是“拍时按脸测光 + 渲染时按区域调色调”，没有一个靠逐个调滤镜。参考页：「人像保护方案」（artifact slug ren-xiang-bao-hu-fang-an）。
- **六步全部实现在共享管线里，14 台相机全继承**：
  - **#1 LUT 后人脸高光软截断**（FilmProcessor，拐点 0.78、天花板 0.93、强度 0.8）：亮度过拐点后平滑压向天花板，只动亮度，C1 连续无台阶。模拟：0.90→0.914，1.00→0.944（不再一片死白）。
  - **#2 LUT 后肤色高光去饱和**（同一趟，强度 0.6）：亮度越接近白越往灰里收，解决 LUT 把肤色推黄、推品红。
  - **#3 LUT 前人脸肩部压平**（拐点 0.6、保留 65%）：脸部亮度 >0.6 的部分压缩 35%，让 LUT 收到的脸没那么亮——从根上治 0.5→0.74 的提亮。模拟：0.80→0.73，0.90→0.795。
  - **#4 双向人脸增益**（FaceBrighten.computeFaceEv）：脸暗提亮（沿用 +0.7 EV 上限，暗部权重）；脸亮压暗（脸部 90 分位亮度 >0.75 时按比例压，最多 -0.5 EV，亮部权重）。90 分位用 256 档直方图算。模拟：P90=0.9 → -0.3 EV（增益 0.812）。
  - **#5 LUT 后肤色钳制**（YCbCr 肤色线 Cr = 1.6·Cb − 26，推 20%，宽肤色门 70≤Cb≤135 / 125≤Cr≤180，只动高光）：模拟验证肤色 (204,153,128) → (203,153,129)，往返正确、偏移极小。起点值，跨肤色实测后再调。
  - **#6 拍时人脸测光**（新文件 analyzer/FaceMeteringAnalyzer.kt）：预览帧跑 ML Kit FAST 检测（节流 1.5 秒一次），有脸就把 AE 测光点设到人脸中心——只设 AE（FLAG_AE），不动对焦/白平衡；脸没动 + 5 秒内不重复设，避免曝光来回跳。坐标：分析器图像已转正，预览 FIT_START，按 min(宽比，高比) 映射到 PreviewView。只在拍照模式启用，加在用例列表最后（组合不支持时 CameraX 先放弃它，预览和拍照不受影响）。开关：设置里的「人像保护」。
- **关键改动**：FaceBrighten.detect() 现在有脸就返回遮罩（以前脸不暗就返回 null——那样 LUT 后的保护没遮罩可用）；Result.liftEv → faceEv（有符号，正提亮负压暗；旧 liftEv 保留为 deprecated 兼容属性）。FilmProcessor.process()/applyCurvesGrainVignette() 参数 faceLiftEv → faceEv；LUT 后的 `lum` 由 val 改 var（保护后重算，供颗粒/光晕/紫边用）。设置里「人像提亮」改名「人像保护」（开关本身不变，pref key 不变）。
- **端到端模拟**：亮脸像素 pre-LUT 0.85 → #4+#3 预处理 0.659 → LUT 后约 0.767 → #1 后 0.767（没保护会到 ~0.95+，直接截断）。
- **构建**：第一次失败——FaceMeteringAnalyzer 里 `mActivity::filmController.isInitialized` 报错（lateinit backing field 不能在类外用属性引用查）；改成 try/catch 直接读（ImageCapturer 也是直接读）。第二次 BUILD SUCCESSFUL（56 秒）。版本：versionCode 14→**15**，versionName "1.9.2"→**"1.10.0"**。APK **44,628,204 字节**（~42.6 MB），package com.lin.filmcam，label 「影」；aapt 验证 9 个 LUT、FaceMeteringAnalyzer 在 dex 里。备份：`docs/reference/backup-2026-11-28-before-1.10/`（FaceBrighten.kt / FilmProcessor.kt / ImageSaver.kt / CamConfig.kt / build.gradle.kts / strings.xml / settings.xml）。下载链接（Muse 存储，2026-11-30 13:47 到期）：https://muse.ai/files/1345919348613407/1167534412451580/iwiqdw70j8sf75ogwz0wgz5g/app-debug.apk。
- **待 lin 真机确认**：(1) 人像还曝不曝（重点：Inst C 和 D FunS 的亮脸）；(2) 脸有没有变灰、变平、和背景“贴上去”的感觉（软截断天花板 0.93 / 肩部 0.65 可调）；(3) 不同肤色下 #5 有没有偏色；(4) #6 预览测光有没有让曝光来回跳、拍的时候有没有变卡；(5) 暗脸提亮还是不是 1.6.0 那版的效果（没动提亮逻辑，但 detect 现在有脸就返回，结果应一致）。

## 1.11.0 五项改动（2026-11-28，versionCode 16 / versionName 1.11.0）

lin 2026-11-28 13:57 的五项要求，全部做了。

### 1. 禁用手动放大 + 去掉放大拉条，只允许固定焦段
- `MainActivity.kt`：删了 `ScaleGestureDetector` / `OnScaleGestureListener`（接口、字段、初始化、onTouch 里的分发、`isZooming` 复位、`zoomBar.showPanel()`、onScale/onScaleBegin/onScaleEnd 三个方法），四个滑动手势守卫里的 `isZooming ||` 前缀去掉；`zoomInIcon` / `zoomOutIcon` 字段、赋值、rotateView 调用一并删了（图标属于被删的 zoom_bar_panel）。
- `activity_main.xml`：整个 `zoom_bar_panel`（zoom_in_icon + ZoomBar + zoom_out_icon）删掉。
- `CamConfig.kt`：bind 成功后 `camera?.cameraControl?.setZoomRatio(1f)`，每次绑定都把 zoom 锁回 1.0x；`zoomStateObserver` 只保留状态记录，不再调 `updateThumb()`；bind 处的 `updateThumb(false)` 调用删掉。
- 死代码清理：`ui/seekbar/ZoomBar.kt` 整个文件删了（它引用了已删的 `zoomBarPanel` 字段，留着编不过）；孤儿资源 `layout/zoom_bar_thumb.xml`、`drawable/zoom_in.xml`、`drawable/zoom_out.xml` 一并删了。
- 注意：`ZoomableImageView.kt`（看照片界面的双指放大）没动——那是看已拍照片的功能，不是拍摄时的手动放大。
- 固定焦段本身不变：24/35/50/85 档位 + 裁切框，相机 zoom 从不动。

### 2. 焦段调节动画：裁切框缩放带 250ms 动画
- `CropFrameView.kt`：新增 `animateCropFactor(target)`——ValueAnimator.ofFloat(cropFactor, target)，250ms，DecelerateInterpolator，更新时改 cropFactor（setter 自带 invalidate）；已在目标值时只 invalidate；onDetachedFromWindow 取消动画防泄漏。焦段数字标签由调用方立即设置，不参与动画。
- `MainActivity.kt`：`updateCropFrame(animate: Boolean = true)`，点档位时默认动画；首次启动的 init 调用改成 `updateCropFrame(animate = false)`，不开机做入场动画。
- 1.8.1 的 rebind 逻辑（24↔裁切档位切换时重新绑定相机）没动。

### 3. 闪光灯按钮移到右上角
- `activity_main.xml`：整个 `film_function_row`（1.5.0 之后里面只剩闪光灯）删掉；`film_flash_button` 重建为根布局的直接子 view，紧跟在 `settings_option` 后面，`alignParentTop + alignParentEnd`，右上角，和左上角的设置齿轮对称。id 不变，MainActivity 的点击监听和 `updateFilmFlashButton()` 不用改。
- 顺手修了 2026-11-28 08:05 的 UI 反馈第 1 条：`strings.xml` 里 `flash_off/on/auto` 从英文 "Flash off/on/auto" 改成 **闪光关 / 闪光开 / 闪光自动**（界面上唯一的英文没了）。

### 4. 焦段选择移到预览框下方、相机选择上方
- `activity_main.xml`：`film_focal_row` 的锚点从 `layout_above="@id/film_param_bar"` 改成 `layout_above="@id/film_selector"`；`film_param_bar` 的锚点从 `layout_above="@id/film_function_row"`（行已删）改成 `layout_above="@id/film_focal_row"`。
- 新顺序（从上到下）：预览 → 参数行（底片/色温/曝光）→ 焦段行（24/35/50/85）→ 相机选择 → 快门行。`film_selector` 仍锚在 `three_buttons` 上方。
- 注意：lin 原话"预览框下方相机选择上方"理解为"紧贴相机选择上方"；如果他本意是紧贴预览框下方，下一版再挪。

### 5. 提示音优化（换了快门声 + 对焦声）
- 原底包 6 个 ogg（GrapheneOS/AOSP 自带）：image_shot 0.41s/7KB、focus_start 0.34s/19KB、timer_increment/final_second 各 0.63s、video_start 0.45s、video_stop 1.02s。
- **快门声换了**：Freesound #520684 "Vintage SLR Shutter"（Tonik1105，CC0 1.0），真实机械单反快门，0.31s，峰值 -2.2dB（原快门峰值只有 -10.1dB，闷），平均音量和原来差不多（-30.5dB vs -30.4dB），所以响度相近、只更脆。来源：StoryCut 免费音效库（CC0，无需署名），直链下载后 ffmpeg 转 OGG Vorbis q5。
- **对焦声换了**：Freesound #760369 "Message Received"（Froey_，CC0 1.0），干净的 1kHz 短"嘀"声，0.12s，峰值 -2.0dB（原对焦声峰值 -16.4dB、主频 660Hz，又轻又闷）。来源同上。
- **没换的**：timer_increment / timer_final_second（倒计时还没做，基本听不到）、video_start / video_stop（录像起止提示，功能性哔声够用）。文件名不变，`TunePlayer.kt` 一行代码没改。
- 候选对比：还下了 "DSLR Shutter Click"（mmaruska，0.45s，现代单反）和 "Camera Shutter"（roachpowder，0.30s），以及 "Vintage Flash and Shutter"（Werra，1.56s，带闪光充电和过片声，太长没用）。胶片相机选复古单反快门最贴题。
- SoundZapp 的 "Camera focus beep" 没用——页面上看不到明确的授权条款，不敢用。

### 构建
- 版本：versionCode 15→**16**，versionName "1.10.0"→**"1.11.0"**。
- 构建过程两次失败都修了：(1) 第一次编不过，`MainActivity.kt:1123-1124` 的 `zoomInIcon/zoomOutIcon` 引用——删字段/赋值/rotate 调用；(2) `CamConfig.kt:277/2040` 的 `mActivity.zoomBar.updateThumb()` 残留——observer 只留状态记录，bind 处删调用；(3) `ZoomBar.kt` 删文件（引用了已删字段）。
- **BUILD SUCCESSFUL**（2026-11-28 ~14:10）。APK **45,405,899 字节（~43.3MB）**，package com.lin.filmcam，versionCode 16 / versionName 1.11.0，label 「影」。
- aapt 验证：`zoom_bar` / `film_function_row` 在资源里 0 处；`film_flash_button` 在；新 ogg 在包内（image_shot 11,288B、focus_start 5,601B）。
- 备份：`docs/reference/backup-2026-11-28-before-1.11/`（注意：这次备份是改完代码、构建前的快照，不是改之前的 1.10.0 原样；原版 image_shot/focus_start ogg 在里面，代码是 1.11.0 改后状态）。
- 下载链接（Muse 存储，2026-11-30 14:11 北京到期）：https://muse.ai/files/1345919348613407/1125478146762584/t9o41rc2ivu36q72a5jk4m7i/app-debug.apk

### 等 lin 真机验证
- 双指捏合是不是真的什么都不放大了；固定焦段切换是否正常。
- 焦段切换时裁切框缩放动画顺不顺，快速连点会不会卡/抽。
- 闪光灯按钮在右上角的位置和"闪光关/开/自动"文字。
- 焦段行是不是在他想要的位置（紧贴相机选择上方，还是他想要紧贴预览框下方）。
- 新快门声（复古单反"咔哒"）和对焦声（短"嘀"）听感如何，音量合不合适。
