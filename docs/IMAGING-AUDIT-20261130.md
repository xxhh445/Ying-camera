# 「影」成像代码核查报告

> 日期：2026-11-30。代码版本：v1.50.0（versionCode 59）。对照文档：`docs/IMAGING-TECHNICAL.md`。
> 原则：**以实际代码为准，文档不一致时以代码为准**。下面列出的是核查出的风险与确认项，不是所有项都是 bug；每项都标注了「确认有问题 / 已核查无问题 / 行为确认、建议后续处理」。
> 本轮落地范围（见 §9）：F1 单解码位图管线、F2 分辨率链路调试记录、F3 处理失败的用户提示、F4 过时注释修正。其余项只记录 + 给独立方案，不在本轮大改。

---

## 1. 曝光与颜色空间

### A1 — 曝光是在 sRGB 编码值上做乘法，不是线性光

- **文档描述**：`IMAGING-TECHNICAL.md` §3.2/§8 说曝光增益 = 2^EV，"线性色调"指 ColorMatrix 运算；未明确说明输入是编码值还是线性光。
- **实际代码行为**：`FilmProcessor.process()` 全程操作 `ARGB_8888` 位图；色温/曝光经 `ColorMatrixColorFilter` 画在 8 位位图上（`FilmProcessor.kt` §1，`toneCanvas.drawBitmap`）。`ColorTemperature.exposureMatrix()` 只是对角增益 2^EV。**没有任何 sRGB→线性光的解码**（全项目 grep `linear/sRGB/ColorSpace`：除"linear 过滤"一条纹理注释外，无任何线性化代码）。"线性色调"指矩阵运算是线性的，不指光学线性光空间。
- **是否确认有问题**：**行为确认，属设计取舍，非 bug**。后果有二：(1) +EV 时高光在编码域被乘亮，255 钳制比线性光下更早丢失高光细节；(2) 色温/曝光矩阵画完后结果钳制到 0–255/通道，**高光在进 LUT/曲线之前就可能被截断**（钳制点：`toneCanvas` 的 ColorMatrix 绘制，以及 `curveLuts()` 的 0–255 查表）。
- **文件/函数**：`film/FilmProcessor.kt:process()`、`film/ColorTemperature.kt:exposureMatrix()/kelvinMatrix()`、`film/FilmProfile.kt:toneMatrix()`。
- **影响范围**：全部 14 台相机 + 调色盘（调色盘矩阵同样作用在编码值上）。对正常曝光照片影响小；对 +EV、大光比高光影响明显。
- **推荐修复**：**本轮不迁移**。现有 LUT（t3mujinpack HaldCLUT、spektrafilm 烘焙）与风格预设都是按显示编码空间设计的，全管线搬到线性光会改变全部 14 台影调。独立方案：用固定测试图 + 固定种子，对比"现有编码域曝光"与"线性光曝光→编码域 LUT"的新旧结果，先出对比数据再决定。
- **验证方法**：固定高光白墙测试图，EV +1/+2，分别走现有管线与线性光实验分支，统计高光裁切像素占比与直方图。

### A2 — LUT 预期的输入颜色空间未明确

- **文档描述**：文档 §5 说 LUT 是 33³ 采样、三线性插值，未说明输入空间。
- **实际代码行为**：CPU `CubeLut.sampleInto()/applyTo()` 输入为 0–255/255 的 sRGB 编码值（`CubeLut.kt`）；GPU shader 同样读 0–1 编码值。`.cube` 文件本身无输入空间声明；t3mujinpack HaldCLUT 按 sRGB 输入设计，spektrafilm 烘焙的 LUT 亦在同一编码域生成（`reference/spektrafilm/spec-fqsr.toml`）。CPU 与 GPU 对此一致。
- **是否确认有问题**：**行为确认，无代码 bug，但文档缺失**。风险在后续：如果有人按线性光输入去烘焙新 LUT，会直接错。
- **文件/函数**：`film/CubeLut.kt:parse()/sampleInto()`、`film/LutPreviewEffect.kt:packLutToBitmap()/SHADER`。
- **影响范围**：9 台 LUT 相机 + 未来 .cube 导入。
- **推荐修复**：在 `CubeLut.kt` 文件头注释 + 本报告中明确写死："内置 LUT 输入为 sRGB 编码值 0–1，非线性光"。不改代码。
- **验证方法**：文档检查；新 LUT 烘焙时用同一张 HaldCLUT  identity 图过一遍，比对输入输出。

---

## 2. 硬件曝光与后期曝光

### A3 — EV 完全属于后期曝光，未调用 CameraX 硬件曝光补偿

- **文档描述**：文档 §8 说 EV 是"后处理曝光，不是相机硬件曝光补偿"。
- **实际代码行为**：**确认属实**。全项目无任何 `setExposureCompensationIndex` 调用。`ExposureBar.kt:32` 注释明确写着从 CameraX 的 `setExposureCompensationIndex` 改成了读/写 `filmController.exposureEv`；唯一用到 CameraX `ExposureState` 的地方是 `CamConfig.kt:2128` 的 `exposureBar.setExposureConfig(it)`，只用来同步滑杆量程显示。`MainActivity.setExposureFromBar()` → `filmController.setExposureEv()` → `ImageSaver.filmExposureEv` → `FilmProcessor.process(exposureEv)`。
- **是否确认有问题**：**行为确认，非 bug，但语义需记录**。EV 滑杆只改输出亮度，不改采集。
- **文件/函数**：`ui/seekbar/ExposureBar.kt`、`ui/activities/MainActivity.kt:setExposureFromBar()`、`film/FilmController.kt:setExposureEv()`、`capturer/ImageSaver.kt:568`。
- **影响范围**：全部拍摄；取景器 EV 浮层、参数行曝光入口、自动模式共用同一状态，无第二套曝光参数（已核查，无重复补偿）。
- **推荐修复**：本轮只记录，不改 EV 滑杆语义。硬件曝光接入提独立方案，需含：设备支持范围（`ExposureState` 的 exposureCompensationRange）、步长（`exposureCompensationStep`）、请求生效时机（绑定后 `cameraControl.setExposureCompensationIndex`）、避免与后期 EV 重复补偿的方法（硬件归零时后期才生效，或两者分档显示）。
- **验证方法**：代码 grep + 真机：EV +2 时观察取景亮度是否实时变（硬件会变，后期只在成片变）。

### A4 — 自动模式对 NT16 的压暗只降输出亮度，不减少采集高光溢出

- **文档描述**：文档 §11 说 NT16 白天额外压 0.3 EV 是为了抵掉其 LUT 的提亮。
- **实际代码行为**：**确认属实**。`AutoMode.decideExposure()` 返回的是后处理 EV（`AutoMode.kt:76-89`），经 `FilmController.exposureEv` 进入 `FilmProcessor`。传感器端已经溢出的高光压不回来；压暗只是把已溢出的 255 往下乘，细节不恢复。
- **是否确认有问题**：**行为确认，非 bug**。在只有后期 EV 的架构下这是唯一能做的事；且 NT16 的问题本就是 LUT 提亮中间调（+0.23），压暗输出是正确对冲。
- **文件/函数**：`film/AutoMode.kt:decideExposure()`。
- **影响范围**：自动模式 + NT16 白天。
- **推荐修复**：不改；硬件曝光方案落地后可重评估。
- **验证方法**：同一场景 NT16 白天自动 vs 手动 0 EV，对比高光直方图。

---

## 3. 重复 JPEG 编码

### A5 — 叠加模式存在两次 JPEG 编解码（已确认，本轮修复 F1）

- **文档描述**：文档 §2 说叠加是"胶片在前、调色盘在后"，未点明中间编解码次数。
- **实际代码行为**：**确认存在**。`ImageSaver.saveImageInner()`：`filmLook != null` 时 `applyFilm()` 解码→处理→**编码 JPEG（质量 95）**；随后调色盘激活时 `applyPalette()` 把刚编好的 JPEG **再解码→套矩阵→再编码 JPEG（质量 95）**。叠加模式（原画 + 叠加相机）必走这条路。
  - 有裁切时：1 次解码（裁切位图预解码）+ 2 次编码。
  - 无裁切时：2 次解码 + 2 次编码。
  - 相机模式：1 次编码；原画 + 调色：1 次编码；原画无调色：0 次编码（原生 JPEG 直通）。
- **文件/函数**：`capturer/ImageSaver.kt:saveImageInner()`、`applyFilm():531`、`applyPalette():616`。
- **影响范围**：全部叠加模式照片。中间 JPEG 是有损环节（95 质量两次量化），叠加照片比相机模式照片多一次量化损失；另有一次多余编解码耗时与内存峰值。
- **推荐修复**：**本轮修复（F1）**：一次解码 → 转正与裁切 → 胶片处理（位图级）→ 调色盘（位图级）→ 最终一次编码。保留处理顺序与参数、不改底片、Bitmap 生命周期单向 ownership、EXIF 只抄一次。见 §9 F1。
- **验证方法**：同一张静态输入图 + 固定种子，新旧链路各跑一遍：尺寸一致、EXIF 一致、像素差异统计（预期：差异只来自去掉一次 JPEG 量化，即新版细节略好、无额外色偏）、耗时/内存对比。

### A6 — 叠加模式丢失 EXIF UserComment（已确认，本轮随 F1 修复）

- **文档描述**：文档 §13.5 说成片重编码后 `UserComment` 写 `影 · {displayName}`。
- **实际代码行为**：**确认丢失**。`FILM_EXIF_TAGS_TO_COPY`（`ImageSaver.kt:830`）**不含 `TAG_USER_COMMENT`**。`applyFilm()` 编码后单独写 `UserComment`；但 `applyPalette()` 抄回 EXIF 时只抄表内标签且自己不写 `UserComment`，于是叠加模式（film→palette）的最终 JPEG 丢掉了"影 · {displayName}"标记。相机模式保留，原画 + 调色模式本来就没有（与旧版一致）。
- **文件/函数**：`capturer/ImageSaver.kt:830`（标签表）、`applyFilm():591`、`applyPalette():651`。
- **影响范围**：全部叠加模式照片（无法再凭 EXIF 识别是哪台相机烤的）。
- **推荐修复**：**本轮随 F1 修复**：合并编码时统一写回 `UserComment`（有胶片且胶片成功时写，无胶片时不写，与旧版各链路行为对齐）。
- **验证方法**：叠加模式拍一张，读最终 JPEG 的 `UserComment`。

---

## 4. 实际分辨率链路

### A7 — 分辨率链路调试记录缺失（已确认，本轮修复 F2）

- **文档描述**：文档 §7.3 说成片约 12.5MP、不是 50MP，归因于 HAL 不暴露 50MP。
- **实际代码行为**：**确认诊断不足**。现有唯一相关日志是 `ImageSaver.kt` 的一行 `Log.d("capture WxH, cropFactor=...")`（EXIF 处理后尺寸 + cropFactor）。以下关键点**均无记录**：CameraX 请求的最大 JPEG 尺寸、原始 JPEG 尺寸、cropRect（CameraX 宽高比裁切）尺寸、解码采样倍率、解码后 Bitmap 尺寸、进入 `FilmProcessor` 的尺寸、最终输出尺寸。`getMaxJpegSize()` 在 `CamConfig.kt:1868` 以 `ResolutionStrategy(maxJpeg, CLOSEST_HIGHER_THEN_LOWER)` + `PREFER_HIGHER_RESOLUTION_OVER_CAPTURE_RATE` 请求最大尺寸，但请求值与实际绑定值都不记录，无法区分"HAL 没给 50MP"还是"请求没生效"。
- **文件/函数**：`capturer/ImageSaver.kt:saveImageInner()`、`app/grapheneos/camera/CamConfig.kt:1612 getMaxJpegSize()/1868`。
- **影响范围**：50MP 问题无法定位；任何分辨率回归无法排查。
- **推荐修复**：**本轮修复（F2）**：有界、可关闭的调试记录（每张照片一行 + 绑定时一行），见 §9 F2。
- **验证方法**：真机拍一张，看 logcat 一行内含全部 7 个尺寸点。

### A8 — 4096 长边上限 + 二次幂采样（行为确认，不改动）

- **文档描述**：文档 §3 说长边超 4096 先按 2 的幂下采样。
- **实际代码行为**：**确认属实**。`FilmProcessor.decodeCapped()`（`MAX_DIMENSION=4096`）与 `ImageSaver.cropCenterRegion()` 同款逻辑：`while (longEdge/sample > 4096) sample *= 2`。后果：长边 5000px 的图采样 2 倍 → 2500px（减半）；6144×8192（50MP）→ 3072×4096；3072×4096 → 不采样。
- **文件/函数**：`film/FilmProcessor.kt:decodeCapped()`、`capturer/ImageSaver.kt:cropCenterRegion()`。
- **影响范围**：全部相机/叠加模式成片；原画无调色模式不走此路（无上限）。
- **推荐修复**：本轮不改上限与采样步进（改动会同时改变颗粒相对尺寸与全部影调）。记录为已知取舍；如需更精细（如 4096 附近用非 2 的幂采样），提独立方案。
- **验证方法**：固定尺寸测试图（5000px 长边）过管线，核对输出尺寸。

### A9 — 原画、相机、叠加三链路输出尺寸不一致（行为确认，记录）

- **文档描述**：文档未明确对比三链路输出尺寸。
- **实际代码行为**：**确认存在结构性差异**。原画无调色 = 原生 JPEG 直通（无 4096 上限）；相机模式与叠加模式 = `decodeCapped` 封顶 4096。当前相机实际输出 12.5MP（3072×4096），三链路输出一致；**一旦相机输出 50MP，原画会出 50MP、相机/叠加只出 3072×4096**。
- **文件/函数**：`capturer/ImageSaver.kt:saveImageInner()`（直通分支 vs `applyFilm/applyPalette` 的 `decodeCapped`）。
- **影响范围**：未来 50MP 落地时三链路尺寸分叉。
- **推荐修复**：本轮不改（50MP 路线本身 deferred）；50MP 方案中必须把三链路封顶策略统一写进去。
- **验证方法**：50MP 输入的固定测试图分别走三链路，对比输出尺寸。

### A10 — 35/50/85mm 实际输出与裁切系数一致（已核查，无问题）

- **核查**：12.5MP 输入 3072×4096：35mm ×24/35 → 2107×2809（与 lin 2026-11-30 实机截图 2107×2809 一致）；50mm ×24/50 → 1475×1966（与截图一致）；85mm ×24/85 → 868×1156。
- **附带发现**：`ImageSaver.kt` 注释"85mm 应为约 2304×1728 而不是 1156×867"是按 50MP 输入 + 横向算的，与现状（12.5MP、竖向）不符，属于过时注释。**本轮随 F4 修正注释**。
- **文件/函数**：`capturer/ImageSaver.kt:cropCenterRegion()/saveImageInner()` 注释。

---

## 5. 预览与成片一致性

### A11 — 无 LUT 相机预览用色罩近似；toCubeLut 未被调用（已确认，独立方案）

- **文档描述**：文档 §12 说无 LUT 档案用色罩 + 暗角 + 颗粒浮层近似；§5.2 说 `toCubeLut` 可把参数化档案采样成 LUT。
- **实际代码行为**：**确认属实**。`LutPreviewEffect.buildEffect()` 在 `lutAsset == null` 时返回 null，调用方回落色罩近似（`MainActivity.applyFilmPreview()`）。`FilmProfile.toCubeLut()` 全项目**无任何生产代码调用**（仅 `CubeLut.kt` 文档注释提到）。
- **覆盖分析**（`toCubeLut` = `toneMatrix()` + `curveLuts()`）：覆盖白平衡/饱和/色温/对比/亮度 + 逐通道曲线（含黑场抬升、白场缩放、高光硬裁、柔和肩部）；**遗漏**：闪光、后期染色（filmGrade）、红色格外艳（redHot）、褪色黑场（fadedBlack），以及全部空间效果（颗粒、暗角、光晕、漏光、柔焦、锐化、紫边、边角柔焦、横向色散）。对 LUT 档案不适用（会 double）。
- **文件/函数**：`film/FilmProfile.kt:toCubeLut()`、`film/LutPreviewEffect.kt:buildEffect()`、`ui/activities/MainActivity.kt:applyFilmPreview()`。
- **影响范围**：5 台无 LUT 相机（CCD R、GRD R、Inst C、LEICA、HASSELBLAD）的预览与成片颜色方向一致但数值不一致（色罩只能近似整体倾向）。
- **推荐修复**：**独立方案，不在本轮实现**：用 `toCubeLut()` 生成预览 LUT（矩阵/曲线/颜色变换进 LUT），颗粒/暗角/光晕等空间效果仍独立处理；不把一张普通 LUT 当成空间效果的替代品。需先做 CPU/GPU 对比测试（见 A14）。
- **验证方法**：同一张静态输入图分别过 CPU 与 GPU 链路，关闭随机/空间效果后比较颜色与明暗（像素差异统计）。

### A12 — GPU LUT 位图精度 8-bit 量化 vs CPU float（已确认，微小差异）

- **文档描述**：文档 §5.3 说 LUT 打包成 1089×33 位图，未提精度。
- **实际代码行为**：**确认存在**。`packLutToBitmap()` 把 LUT 浮点值量化为 8 位（`(v*255).toInt()`）存进 `ARGB_8888` 位图；CPU `sampleInto()` 用 float 原始数据。最大量化误差约 1/255 ≈ 0.004/通道。
- **文件/函数**：`film/LutPreviewEffect.kt:packLutToBitmap()`、`film/CubeLut.kt:sampleInto()`。
- **影响范围**：9 台 LUT 相机的预览 vs 成片，差异约 ±1 个 8 位级，肉眼不可见。
- **推荐修复**：不修复（8 位是位图格式固有限制；改 half-float 纹理收益极小）。
- **验证方法**：A11 的 CPU/GPU 对比测试会包含此项（预期差异 ≤1/255）。

### A13 — texel 中心采样、DOMAIN、钳制、链顺序（已核查，无问题）

- **核查结果**：
  - texel 中心采样：shader `lutSample()` 用 `+0.5` 偏移（`LutPreviewEffect.kt:SHADER`），文件注释称已用 Python 对 `fqsr.cube` 验证、与 CPU 三线性插值最大误差 1.5e-07。`BitmapShader` 三参构造默认双线性过滤，但在纹素正中心采样时双线性返回的正是该纹素值，故无重复插值误差。**无问题**。
  - DOMAIN_MIN/MAX：CPU `CubeLut.parse()` 把数据归一化到 DOMAIN；GPU 用同一份归一化后的 `lut.data` 打包。两者一致。**无问题**。
  - 钳制：CPU `sampleInto()` 输入钳制 0–1；GPU shader 在查 LUT 前 `clamp(rgb, 0, 1)`。一致。**无问题**。
  - 链顺序：CPU 胶片→调色盘；GPU `createChainEffect(paletteEffect, lutEffect)`（outer=palette、inner=lut，先 inner 后 outer）= LUT 先、盘后。一致。**无问题**。
  - CPU/GPU 色温/曝光顺序：CPU 色温/曝光矩阵在 LUT 之前；GPU shader 同样先乘增益再查 LUT。一致。**无问题**。
- **文件/函数**：`film/LutPreviewEffect.kt:SHADER/buildEffect()`、`ui/activities/MainActivity.kt:applyOverlayPreview()`。

### A14 — 非 LUT 叠加预览的叠加顺序与成片相反（已确认，预览近似固有差异）

- **文档描述**：文档 §12 说叠加预览用 `createChainEffect` 链起来，未提非 LUT 路径。
- **实际代码行为**：**确认存在**。有 LUT 的叠加：LUT shader（含色温/曝光）→ 调色盘链，与成片一致。**无 LUT 的叠加**：调色盘是挂在 PreviewView 上的 `RenderEffect`，而色温/曝光/档案色罩是盖在 PreviewView 之上的独立 View（`filmTempTint/filmExpTint/filmTint`，`applyFilmParamPreview()` 用 ≤0.10/0.18 alpha 的橙/蓝/白/黑遮罩近似），渲染顺序是盘先、色罩后，与成片（色温/曝光→档案→盘）相反。
- **文件/函数**：`ui/activities/MainActivity.kt:applyOverlayPreview()/applyFilmParamPreview()`。
- **影响范围**：仅预览（5 台无 LUT 相机的叠加态），且色罩本身就是粗近似，顺序颠倒的实际视觉影响小。
- **推荐修复**：不单独修；A11 的预览 LUT 方案落地后此路径消失（色罩不再需要）。
- **验证方法**：无 LUT 相机叠加态，预览与成片并排对比。

---

## 6. 裁切与物理镜头

### A15 — 裁切框与成片对齐（已核查，无问题；一处理论 edge 待设备验证）

- **核查结果**：
  - `CropFrameView` 的框 = 以自身中心、宽高各 ×cropFactor 的矩形；成片 `cropCenterRegion()` = 以 JPEG 中心、宽高各 ×cropFactor 的矩形。两者同构。**一致**。
  - 视图对齐：`CropFrameView` 在布局里四边约束到 `@id/preview`，与 PreviewView 同界（`activity_main.xml:54`）；`PreviewView` 的 `dimensionRatio` 由 `applyPreviewRatio()` 按当前宽高比设置跟随（4:3→3:4，16:9→9:16，`ktx/PreviewView.kt`），故 4:3 与 16:9 下视图比例都与流比例一致；`scaleType=FIT_START` 在比例一致时为精确填充，无 letterbox。**无问题**。
  - 旋转：中心裁切对旋转不敏感（对称），成片转正后仍是中心区域。**无问题**。
  - 前摄镜像：中心对称，裁切矩形不受镜像影响；EXIF 翻转由 `processExif()` 处理。**无问题**。
  - 理论 edge：若 HAL 无法提供精确的 4:3/16:9（`AspectRatioStrategy.FALLBACK_RULE_AUTO` 回落到近似比例），`FIT_START` 会产生数 px 的 letterbox，框与显示画面错开数 px。未在真机上观测到，记录为待验证。
- **文件/函数**：`ui/CropFrameView.kt:onDraw()`、`capturer/ImageSaver.kt:cropCenterRegion()`、`ktx/PreviewView.kt:applyPreviewRatio()`、`res/layout/activity_main.xml:28-61`。
- **验证方法**：真机 4:3 与 16:9 各拍一张裁切档，对比取景框与成片边缘。

### A16 — zoomRatio=5 只是请求，不保证用了物理长焦；超范围静默夹取（行为确认）

- **文档描述**：文档 §7 说 120mm 是"5× 潜望长焦原生镜头"，易误读为已确认用了物理长焦。
- **实际代码行为**：**确认只是请求**。镜头切换 = `cameraControl.setZoomRatio(zoomRatioForFocal())`（`CamConfig.kt:1599/2064`），作用在逻辑相机上；是否切到物理长焦由 HAL 决定，代码无法得知，也未读取活跃物理相机 id。`zoomRatioForFocal()` 会把目标夹到相机实际 `[minZoomRatio, maxZoomRatio]` 并只写一条警告日志；若设备最大变焦 <5，120mm 实际只跑到夹取后的倍率，但界面仍显示 120mm。
- **文件/函数**：`app/grapheneos/camera/CamConfig.kt:zoomRatioForFocal()/applyFocalZoomRatio()`、`film/FilmController.kt:zoomRatio`。
- **影响范围**：全部设备的 14mm（0.6×）与 120mm（5×）；低端设备更明显。
- **推荐修复**：本轮不改 UI 语义；在 F2 调试记录中顺带记录请求倍率，并在 `zoomRatioForFocal()` 的夹取警告已存在的基础上，文档中把"原生镜头"改述为"请求倍率"（见 A17 关联说明）。读取活跃物理相机 id（Camera2 `LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID`）提独立方案。
- **验证方法**：真机看夹取警告日志；多设备对比 120mm 成片视角。

### A17 — 文档"原生镜头"表述需收紧（文档问题，非代码 bug）

- `IMAGING-TECHNICAL.md` §7 把 14/24/120mm 写为"原生镜头"，把 zoomRatio 等同于物理镜头。按 A16，应改述为"请求变焦倍率 0.6×/1×/5×，是否切物理镜头由 HAL 决定"。**只改文档表述，不改代码**（本轮不做，记在此处备查）。

---

## 7. 二次编辑与底片

### A18 — Photo 缺少复现所需的关键参数（已确认，数据库迁移 deferred）

- **文档描述**：文档 §13.3 列了二次换滤镜的已知限制（色温/曝光不重跑、人像保护不重跑）。
- **实际代码行为**：**确认缺失**。`Photo` 实体（`album/Photo.kt`）存有：路径、底片路径、takenAt、cameraId/Code、focalLengthMm、宽高/大小、paletteTone/Color/Intensity、paletteStyleId、overlayCameraId、收藏/导出、editRecipe。**缺失**：后期色温（tempKelvin）、后期曝光（exposureEv）、调色盘暖度（paletteWarmth，现由 styleId 查表推导）、相机档案版本或 LUT 标识、人像保护状态（遮罩/faceEv）、水印开关配置、成像引擎/配方版本。`editRecipe` 目前只存 `frameId`（`album/EditRecipe.kt`）。
- **后果**：同一底片、同一配方重跑时：色温按自动、曝光按 0（与拍摄时可能不同）；风格暖度随当前代码表走（以后改表会改写旧照片）；LUT 文件若更新，旧照片按新 LUT 重跑；水印恒加（见 A19）。**不可完全复现**。
- **文件/函数**：`album/Photo.kt`、`album/AlbumRefilter.kt:refilterJpeg()`、`capturer/ImageSaver.kt:recordAlbumPhoto()`。
- **推荐修复**：**数据库迁移 deferred**。独立方案：Photo 加字段（tempKelvin?、exposureEv、paletteWarmth、profileVersion/lutAsset、水印开关、engineVersion）+ Room 迁移（不丢已有照片与编辑记录）+ 旧照片缺字段时用兼容默认值（自动/0/当前风格暖度），不伪造历史参数。
- **验证方法**：建一张全参数照片 → 改一次代码表 → 重跑，对比是否复现。

### A19 — 二次换滤镜恒加水印，与拍摄时开关不一致（已确认，根因 A18）

- **实际代码行为**：**确认**。`AlbumRefilter.refilterJpeg()` 无条件计算 `watermarkText` 并传入 `FilmProcessor.process()`；而拍摄时 `ImageSaver.applyFilm()` 只在水印开关开时传。用户拍摄时关了水印，换一次滤镜后照片会被打上水印。
- **文件/函数**：`album/AlbumRefilter.kt:refilterJpeg()`、`capturer/ImageSaver.kt:applyFilm()`。
- **影响范围**：全部二次换滤镜（水印关着的用户）。
- **推荐修复**：本轮不改（修它需要先存水印配置，即 A18 的迁移）。记录；迁移方案中把水印开关纳入 Photo 字段后，refilter 按存的值决定。
- **验证方法**：关水印拍一张 → 换滤镜 → 检查成片有无水印。

### A20 — 原画无叠加模式不保存底片（已确认，提兼容方案，不改数据）

- **实际代码行为**：**确认**。`saveOriginalPhoto()` 要求 `filmLook != null`（`ImageSaver.kt:349`）；`recordAlbumPhoto()` 记 `origFile` 时同样要求 `filmLook != null`。纯原画照片（无叠加）即使开了「保留原始照片」也没有底片，永远换不了相机，只能换相框。
- **文件/函数**：`capturer/ImageSaver.kt:349/731`、`album/AlbumRefilter.kt`（无底片时返回 null）。
- **推荐修复**：**兼容方案（不实施）**：开了「保留原始照片」时，原画无叠加也存底片——底片即相机原生 JPEG（未处理、无裁切外损失）；重跑时按"原画底片 + 新相机管线"处理；旧照片（无底片）保持现状，UI 仍显示"这张没留底片"。不静默改写已有数据，不动已有成片。此方案需与 A18 的字段方案一起评审（底片语义变化）。
- **验证方法**：开着开关拍一张原画 → 检查有无 `_orig` 文件 → 换滤镜是否可用。

---

## 8. 异常回退

### A21 — 胶片/调色失败回退保留裁切（已核查，无问题）

- **核查结果**：胶片失败时 `processedJpegBytes = originalJpegBytes`，而 `originalJpegBytes` 在裁切时就是**裁切后重编码的 JPEG**（`ImageSaver.kt:275-283`：`originalJpegBytes = encodeBitmapWithExif(croppedBitmap, srcExif)`，且 `if (croppedBitmap != null) processedJpegBytes = originalJpegBytes`）。调色失败回退到套盘前的成片（已裁切）。**裁切与方向均保留，无问题**。此前怀疑"85mm 回退成全幅"不成立，特此记录。
- **文件/函数**：`capturer/ImageSaver.kt:saveImageInner()`。

### A22 — 裁切失败静默回退全幅，用户不知道（已确认，本轮修复 F3）

- **实际代码行为**：**确认**。`cropCenterRegion` 抛错时 `catch` 只写 `Log.w("focal crop failed, keeping full photo")`，`croppedBitmap = null`，随后按全幅继续。用户选了 85mm，拿到一张全幅照片，无任何提示。
- **文件/函数**：`capturer/ImageSaver.kt:saveImageInner()` 裁切 try/catch。
- **影响范围**：裁切失败的极小概率路径（区域解码异常），但一旦发生即构图错误且静默。
- **推荐修复**：**本轮修复（F3）**：主线程 Toast 提示"裁切失败，已保留完整照片"。
- **验证方法**：代码检查；真机无法稳定复现，属防御性提示。

### A23 — 胶片/调色失败仅写日志，用户不知道（已确认，本轮修复 F3）

- **实际代码行为**：**确认**。胶片失败与调色失败都只 `Log.w`，回退后继续保存，用户无从知道这张照片没套上影调。
- **文件/函数**：`capturer/ImageSaver.kt:saveImageInner()` 两处 catch。
- **影响范围**：处理失败路径；照片本身不丢，但影调静默丢失。
- **推荐修复**：**本轮修复（F3）**：主线程 Toast 提示"影调处理失败，已保留原图"。
- **验证方法**：代码检查；可人为制造失败（如临时损坏 LUT）验证提示出现。

### A24 — 数据库记录失败导致孤儿文件，无提示（已确认，本轮修复 F3 部分）

- **实际代码行为**：**确认**。`AlbumRepository.record()` 内部 catch 异常返回 -1L（`AlbumRepository.kt:29`），调用方 `recordAlbumPhoto()` 不检查返回值；`saveImageInner()` 的外层 catch 也只 `Log.w`。文件已落盘、数据库无记录 → 相册里看不到这张照片（磁盘有孤儿文件）。反向一致：写文件失败时抛异常、不会记数据库（`recordAlbumPhoto` 在写文件之后），故不会出现"有记录无文件"（另有自愈清理反向残留）。
- **文件/函数**：`album/AlbumRepository.kt:record()`、`capturer/ImageSaver.kt:recordAlbumPhoto()/saveImageInner()`。
- **影响范围**：数据库写入失败的极小概率路径。
- **推荐修复**：**本轮修复（F3）**：检查 `record()` 返回值，-1 时 Toast 提示"照片已保存，但未记入相册"。不改事务模型（文件与数据库跨系统无真事务；Room 失败率极低，提示 + 日志已足够）。
- **验证方法**：代码检查；可临时让 DAO 抛错验证提示。

### A25 — 底片保存失败不影响成片（已核查，无问题）

- `saveOriginalPhoto()` 失败只记日志；`recordAlbumPhoto()` 记 `origFile` 时检查文件存在，不存在则 `origFilePath=null`，数据库与文件一致。**无问题**。

---

## 9. 本轮落地（v1.51.0）

| 编号 | 改动 | 对应核查项 | 文件 |
|---|---|---|---|
| F1 | 单解码位图管线：一次解码 → 转正与裁切 → 胶片处理（位图级）→ 调色盘（位图级）→ 最终一次编码；去掉叠加模式的中间 JPEG 编解码；合并编码时统一写回 UserComment | A5、A6 | `capturer/ImageSaver.kt` |
| F2 | 分辨率链路调试记录：每张照片一行（含原始/裁切/解码/处理/输出尺寸、采样、质量、焦段），绑定时一行（请求的 maxJpeg 尺寸）；`LOG_IMAGING_CHAIN` 常量可关闭 | A7、A16（部分） | `capturer/ImageSaver.kt`、`app/grapheneos/camera/CamConfig.kt` |
| F3 | 处理失败的用户提示：胶片/调色/裁切/数据库记录失败时主线程 Toast（不只记日志） | A22、A23、A24 | `capturer/ImageSaver.kt` |
| F4 | 修正过时的 85mm 期望尺寸注释 | A10 | `capturer/ImageSaver.kt` |

**明确不做的（独立方案）**：硬件曝光接入（A3）、全管线颜色空间迁移（A1）、人像保护算法、颗粒/锐化/光晕顺序、自动选机策略、50MP 拍摄路线（A7/A9）、新的配方存储与数据库迁移（A18/A19/A20）、预览 LUT（A11）。

**水印位置**：F1 保持水印在胶片阶段、调色盘之前（与旧版一致）；将水印移到最后属于可见行为变更，已拆开，不在本轮做。

## 10. 验证计划（F1–F4）

- 固定测试图 + 固定种子，对比修改前后：原画无调色、原画带调色、相机模式、原画叠加相机、有 LUT / 无 LUT、六档焦段、高光白墙、暗部、肤色、彩色渐变、细密纹理、有人脸/无人脸、处理异常回退。
- 输出：各阶段及最终尺寸、耗时与内存、EXIF 关键字段、新旧视觉对比与像素差异统计。
- 去掉中间 JPEG 编码后，结果不必与旧版逐像素相同，但须解释差异（预期：仅去掉一次 JPEG 量化，无额外色偏、裁切变化或画质下降）。
- **设备相关未验证项**：真机 logcat 的链路日志、Toast 的实际出现、50MP 行为、多设备变焦夹取、16:9 下 HAL 回落比例——均需 lin 实机验证。
