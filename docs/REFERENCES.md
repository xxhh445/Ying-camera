# 参考项目（只看思路和结构，抄代码前先核对协议）

lin 2026-11-27 要求：多借鉴 GitHub 上的开源项目，不要全程埋头苦干。
以下是在 GitHub 上找到的、和本项目直接相关的开源项目。借鉴时只参考
README、设计文档和关键结构；复制代码、图片或 LUT 文件之前，必须先核对
该仓库的 LICENSE，并把协议和来源记下来。

## 1. 523co/aub-camera — 最优先参考，和我们底包相同

- https://github.com/523co/aub-camera
- 一句话：基于 Open Camera + GrapheneOS Camera 的相机 App，UI 是
  GrapheneOS Camera 风格，新增 5 个拍照模式。
- 和我们 v1 直接对应的模式：
  - **2000s（2000 年代数码）**：2MP 输出、软镜头、过度锐化光晕、冲撞的
    CCD 色彩偏冷、高光硬裁切、紫边、阴影斑驳噪点、暗角、JPEG 压缩感、
    经典橙色七段数码日期戳（当天日期 / 复古 '04 年 / 关）。
  - **35mm 一次性相机**：暖色消费胶片、黄高光、微绿阴影、褪色黑场、
    高光柔和滚落（不硬裁）、成团颗粒、亮灯周围红橙色光晕、塑料镜头
    软角带色散、重暗角；可选漏光（每张不一样的橙色光 streak）和
    闪光灯效果（主体亮、背景沉入黑暗）。
  - 另外还有人像虚化、CPL 偏振镜模拟、PS2 游戏机画风。
- 取景器里有近似实时预览，照片按模式加后缀保存，全程本机处理。
- **注意**：它基于 Open Camera（GPL-3.0），抄它的实现前必须先确认
  其 LICENSE 对我们的影响（GPL 要求衍生作品同样开源）；只看思路
  不受限，抄代码要合规。

## 2. VirtuaTOA/Spektrafilm-android — 胶片模拟的“科学”标杆

- https://github.com/VirtuaTOA/Spektrafilm-android
- 物理光谱胶片模拟：给每个像素重建光谱、用真实光谱灵敏度的虚拟乳剂
  曝光、按实测密度曲线显影染料、虚拟放大机印到相纸上再扫描。
- 28 个胶片/相纸档案；取景器里是 LUT 烤出来的实时预览；拍 RAW DNG
  后台完整显影。需要 Camera2 RAW 支持。
- 参考价值：什么叫“真实的滤镜感觉”的上限；它的 LUT 生成思路和
  胶片档案结构值得学。v1 不做全光谱模拟（太重），但滤镜管线的
  设计可以往这个方向留口子。

## 3. Delectible/Darkroom — 胶片模型的清晰写法（Flutter 项目）

- https://github.com/Delectible/Darkroom（docs/DEVELOPMENT.md）
- 每个胶片是一个 FilmProfile，经 FilmModel 算出 33³ 3D LUT；一个模型
  同时喂取景器、成片和视频。
- 关键手法：显示线性输入 → 全色混合（黑白）→ 层间串扰和白平衡 →
  逐通道特征曲线 `y = W·x^g/(x^g+m^g)`（不同通道对比度不同，做出
  真实交叉色调，如 Portra 冷阴影暖高光）→ OKLCh 色相微调 →
  扫描黑场提升和高光封顶；高光在胶片肩部柔和滚落而不是裁切。
- 参考价值：v1 的四个胶片机可以按这个结构写成“档案 + 曲线参数”，
  而不是四个写死的矩阵。

## 4. Nielk74/ricoh-gr3-android — 胶片模拟研究文档

- https://github.com/Nielk74/ricoh-gr3-android（research/FILM_EMULATION.md）
- FilmLutFactory 用 33³ 变换做显式的负片 → 正片系统：曝光形成绝对光密度
  `D = -log10(T)`（含片基/灰雾和染料容量），密度层耦合、负片透射率、
  印相；精确的 sRGB 传递函数和线性亮度；光晕用宽红底反光瓣 + 紧乳剂
  散射瓣；PhysicalFilmGrain 在物理胶片坐标上定义确定性无限颗粒场。
- 参考价值：V1.md 里“未来计划”那套管线的具体落法，照着它的分层写。

## 5. cats-oss/android-gpuimage — GPU 滤镜库（Apache 2.0）

- https://github.com/cats-oss/android-gpuimage
- 基于 OpenGL 的 Android 滤镜库（iOS GPUImage 思路），自带 LUT、
  色调曲线（.acv）、暗角、高斯模糊、饱和/对比/曝光等几十个滤镜，
  shader 和 iOS 版通用，方便移植。
- Apache 2.0，引用或借鉴都方便。
- 参考价值：v1 实时预览和烤片的 GPU 管线可以直接用它的思路
  （甚至直接依赖这个库），不用从零写 OpenGL。

## 6. SpektraLab / spektrafilm — 光谱胶片模拟的源头（lin 2026-11-27 指出）

- 上游：andreavolpato/spektrafilm（Python，物理光谱模拟的源头研究项目）。
- SpektraLab：JamesQiu2005/SpektraLab，macOS 胶片和印相模拟器，
  SwiftUI + Metal/C++ 渲染引擎，是 spektrafilm 的一个 fork。
- Android 移植：
  - SAINTTaiYi/SpektraLab-Android：SpektraLab 引擎的非官方 Android
    移植（Vulkan），RAW 进、物理建模的胶片出。
  - VirtuaTOA/Spektrafilm-android：spektrafilm 引擎的原生移植，
    Jetpack Compose 编辑器 + 内置胶片相机；thetechgeekko/
    Spektrafilm-android 是同源的活跃 fork（v0.10.0，全走 Vulkan
    渲染，28 个胶片/相纸档案）。
- 原理（和我们 V1.md“未来计划”里要的“真实感”是同一套东西）：
  给每个像素重建光谱 → 用真实光谱灵敏度的虚拟乳剂曝光 → 按实测
  密度曲线显影染料 → 虚拟放大机印到相纸上 → 扫描；81 个光谱波段
  （380–780nm，5nm 步进）；取景器是把效果烤进 3D LUT 后 GPU 实时
  应用，快门拍 RAW DNG，后台再走完整模拟显影。
- **协议红线：GPLv3**。整个 App 是 GPLv3 衍生品（CLAUDE.md、NOTICE.md、
  README 均有注明）。**不能把它的引擎代码直接抄进我们的 MIT 应用，
  否则我们的 App 也得按 GPL 开源。** 只能看思路、看结构、看胶片档案
  的组织方式；v1 保持我们自己的轻量管线（ColorMatrix 近似 + LUT
  支持），以后如果想上光谱引擎，要么单独做一个 GPL 组件，要么只
  参考它的模型自己重写。
- **工程代价**：工具链很重——JDK 21、NDK r28c、CMake、Vulkan、
  Gradle 9.5 / AGP 9.3；Release 构建还曾出现过导出黑图的问题。
  v1 不引入，只做参考。

## 借鉴原则

- 先读 README / 设计文档，再看关键文件结构；不直接整仓复制。
- 抄代码、shader、LUT、图片素材之前，先确认 LICENSE：
  MIT / Apache 2.0 宽松；GPL-3.0（Open Camera 系）要求衍生开源，
  抄之前先汇报。
- 借鉴来的东西要在 docs/BASE.md 或对应文档里记一笔：来源、协议、
  用了哪部分。

## 2026-11-27 晚：5 个开源胶片项目评估（lin 让浏览，觉得现在影调不够好）

### 结论先说
- **最能直接用：t3mujinpack（MIT）**——Darktable 胶片预设，Lab 色调曲线 + HaldCLUT 都是现成的数值，可以直接翻译成我们的 FilmProfile 参数或转 .cube 导入。许可证 MIT，和我们的 MIT 底包兼容。
- **只能当参考工具、不能嵌代码：fotufilm（Apache 2.0）和 negs（GPL-3.0）**——光谱引擎最真，但 fotufilm 是 Swift + Halide（不是 Android/Kotlin，移植量巨大），negs 是 GPL-3.0（代码不能进 MIT 应用，和 SpektraLab 同一条红线）。两者都能导出 .cube LUT，可以拿来做参照、校验我们的颜色。
- **不推荐：G'MIC、recipe-lab**——G'MIC 是 C++ 大框架，集成太重，且胶片部分是 CLUT 拼出来的，不如上面真；recipe-lab 是 GPL-3.0 且参数是索尼机身专用的，翻译到我们管线要靠猜，只有 GRD R 的理光配方能当个方向参考。

### 逐个评估
1. **DhaliwalX/fotufilm-engine（Apache 2.0，230 stars）**：光谱胶片模拟引擎，81 波长采样，40+ 胶卷（Portra、Gold 200、Fuji C200、CineStill 800T）。能导出 .cube LUT，也能实时渲染。问题是 Swift + Halide，只跑 macOS/iOS/Flutter，没有 Android/Kotlin 版本；把光谱引擎移植过来是重写级别的工作量。可用的是它导出的 .cube LUT（颜色部分），颗粒/光晕还得靠我们自己的管线。
2. **noahhaasis/negs（GPL-3.0，105 stars）**：Spektrafilm 光谱模拟的 Rust + Vulkan 移植，70+ 胶卷，有 Android 版。颜色最扎实，halation（红光晕）、颗粒、纸底色都能单独控。但 **GPL-3.0 代码不能复制进 MIT 应用**（和 SpektraLab 同一条红线）。只能用它导出 .cube LUT 当参照。
3. **t3mujinpack/t3mujinpack（MIT，1097 stars）**：Darktable 胶片预设集合。.dtstyle 文件里是 Lab 色调曲线 + 通道混合器的具体数值，haldcluts 目录里是 HaldCLUT。相关胶卷齐全：Kodak Gold 200、Portra 160/400、Fuji Superia 100/200/400、Agfa Vista 100/200/400、CineStill 800T、Fuji Pro 400H——正好对应我们的 D FunS、FQS R、DQS、CPM35、NT16、FXN R。MIT 许可证兼容。**这是改进影调最直接的路：把 Lab 曲线翻译成 FilmProfile 的逐通道曲线参数，或把 HaldCLUT 转 .cube 导入。**
4. **GreycLab/gmic（CeCILL，LGPL-like）**：C++ 图像处理大框架，640+ 滤镜，有胶片模拟 CLUT。libgmic 可以链进第三方应用，但整个框架太大，不适合塞进手机相机应用；胶片模拟是 CLUT 拼的，真实性不如光谱引擎。只能拿它的 CLUT 当参照，不推荐做主来源。
5. **voxivoid/recipe-lab-sony-pmca（GPL-3.0，1434 stars）**：跑在索尼机身上的配方应用，76 个配方（富士模拟、理光 GR、柯达等）。**GPL-3.0，不能抄代码。**而且配方参数是索尼机身的 Creative Style / 饱和 / 对比 / 锐度 / 白平衡，没法直接翻译成我们的管线参数，只能看个方向（理光 GR 的 Positive Film / Retro 对 GRD R 有参考价值）。
