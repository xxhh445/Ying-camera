# 12 台新相机（DAZZ 影调）— 设计稿

lin 2026-11-27 18:07 提出：想加这 12 款 DAZZ 相机的滤镜（名字与影调描述是 lin 原话）。

## 先说清楚的两件事

1. **名字按 lin 给的 DAZZ 代号**（FXN R、FQS R……），影调按他给的一句话描述，
   参数是我们按描述从零调的近似值。DAZZ 是闭源商业产品，没有公开的配方、
   LUT 或代码可抄，这里没有任何 DAZZ 的素材、图标或滤镜实现被复制。
2. **加相机在代码上已经很容易**：`buildFilmSelector()`（MainActivity.kt，v1.4
   已落地，2026-11-27 18:05 左右写进工程）按 `FilmLooks.ALL` 自动生成卡片，
   加一台相机 = 在 FilmLooks 里加一个 FilmProfile，不用改 UI 代码。
   但 APK 还没重新出过（仍是 16:27 的 v1.2），这 12 台要等出包窗口才能到 lin 手机上。

## 现状盘点

已有 5 台：K2000 千禧卡片、 C35 彩色负片、D88 一次性胶片、F1 闪光灯、B400 黑白胶片。
加完这 12 台一共 17 台。17 张卡片横向排会很长——以后需要 DAZZ 式的相机列表页
（样图/管理，可隐藏不用的），已在未来计划里；先让横条滚动顶着。

## 影调重叠说明

- CCD R 与已有 K2000 都是 Y2K CCD 路子：K2000 是通用冷硬艳；CCD R 专做
  「闪光灯人像」= CCD 配方 + 闪光灯径向衰减，肤色稍柔。
- D FunS、DQS 与已有 D88 都是 一次性路子：D88 是标准暖糊漏光；D FunS 饱和
  更高（柯达味）；DQS 更平、更褪（平价味）。
- 其余 9 台与现有 5 台不重叠。

## 12 台参数（起点值，真机实拍后再微调）

参数字段见 FilmProfile.kt；未列出的字段取默认值或沿用同类配方。
grain 一律用 v1.2 的平滑值噪声，不回退逐像素噪点。

### 1. FXN R — 富士暖调胶片（小红书顶流）
- 基底：C35（彩色负片）再加暖。wbGains (1.03, 1.00, 0.95)，saturation 1.10，
  warmth 0.15，contrast 0.98，brightness 0.01。
- 曲线：curveGamma (1.00, 1.00, 0.96)，curveMid (0.54, 0.50, 0.46)
  （高光偏暖、暗部微冷的交叉色调，富士味）；blackLift 0.04，whiteScale 0.98，
  filmShoulder true。
- 颗粒：grainAmp 0.05，MIDTONE，grainChroma 0.014；暗角 0.30；光晕 0.25/暖 0.6；
  漏光 0。
- 预览：previewTint 0xFFFFB36B，alpha 0.07；previewVignetteAlpha 0.30；
  previewGrainAlpha 0.40。

### 2. FQS R — 晴天外景胶片
- 明亮、干净、天空保得住：saturation 1.15，contrast 1.05，brightness 0.02。
- 白平衡微冷保天空：wbGains (0.98, 1.00, 1.05)；highlightKnee 0.90，
  highlightSlope 1.3（肩部比 CCD 软，天空留层次）。
- 曲线：curveGamma (1.02, 1.00, 1.00)，curveMid (0.50, 0.50, 0.50)；
  blackLift 0.02。
- 颗粒：grainAmp 0.04，MIDTONE；暗角 0.20；光晕 0.20/暖 0.5；漏光 0。
- 预览：previewTint 0xFF9FC4E8（淡天蓝），alpha 0.05；previewVignetteAlpha 0.20；
  previewGrainAlpha 0.35。

### 3. CCD R — Y2K 冷白 CCD 闪光灯人像
- 基底：CCD（K2000）配方 + 闪光。wbGains (0.965, 1.00, 1.07)，saturation 1.22，
  contrast 1.10，redHot 0.08，highlightKnee 0.86，highlightSlope 1.9（硬裁）。
- flash true（径向闪光衰减，中心亮、背景暗）；soften true；sharpenAmount 0.95；
  fringeStrength 1.0（紫边）。
- 颗粒：grainAmp 0.02，SHADOW，grainChroma 0.055；暗角 0.22；光晕 0；漏光 0。
- 预览：previewTint 0xFF6E8FC4，alpha 0.06；previewVignetteAlpha 0.22；
  previewGrainAlpha 0.30。

### 4. GRD R — 理光蓝绿色调，静物风景
- 冷调 + 绿暗部：wbGains (0.97, 1.02, 1.05)，saturation 1.05，contrast 1.08。
- 曲线：curveGamma (1.06, 0.98, 1.00)，curveMid (0.48, 0.52, 0.50)
  （绿通道中间调抬起，暗部泛绿）；blackLift 0.02，whiteScale 0.98。
- 颗粒：grainAmp 0.045，MIDTONE；暗角 0.30；光晕 0.15/暖 0.3；漏光 0。
- 预览：previewTint 0xFF7FB8A8（蓝绿），alpha 0.06；previewVignetteAlpha 0.30；
  previewGrainAlpha 0.35。

### 5. D FunS — 高饱和柯达一次性胶片机
- 基底：一次性（D88）+ 高饱和。saturation 1.18，contrast 1.02，brightness 0.02。
- filmGrade true（黄高光、绿暗部）；filmShoulder true；fadedBlack (0.04, 0.045, 0.045)。
- 颗粒：grainAmp 0.055，MIDTONE，grainChroma 0.019；暗角 0.42；光晕 0.40/暖 0.85；
  漏光 0.5；cornerSoften 1.0；chromaticAberration 0.006。
- 预览：previewTint 0xFFFFD28A，alpha 0.10；previewVignetteAlpha 0.35；
  previewGrainAlpha 0.50。

### 6. DQS — 平价一次性胶片相机
- 基底：一次性（D88）再平再褪。saturation 0.95，contrast 0.92，brightness 0.02。
- filmGrade true；filmShoulder true；fadedBlack (0.06, 0.06, 0.06)（黑场浮得更高）。
- 颗粒：grainAmp 0.06，MIDTONE；暗角 0.45；光晕 0.30/暖 0.85；漏光 0.5；
  cornerSoften 1.0；chromaticAberration 0.008。
- 预览：previewTint 0xFFFFD28A，alpha 0.08；previewVignetteAlpha 0.35；
  previewGrainAlpha 0.50。

### 7. S 67 — 美食复古黄调
- 暖黄、柔：wbGains (1.06, 1.00, 0.92)，saturation 1.12，warmth 0.20，
  contrast 0.95，brightness 0.01。
- 曲线：curveGamma (1.00, 1.00, 0.96)，curveMid (0.54, 0.50, 0.46)；
  blackLift 0.05；filmShoulder true。
- 颗粒：grainAmp 0.05，MIDTONE；暗角 0.35；光晕 0.30/暖 0.8；漏光 0。
- 预览：previewTint 0xFFFFC46B（蛋黄），alpha 0.08；previewVignetteAlpha 0.35；
  previewGrainAlpha 0.40。

### 8. Classic U — 日落夜景重颗粒
- 暖、暗、颗粒重：saturation 1.08，warmth 0.18，contrast 1.12，brightness -0.02。
- 曲线：curveGamma (1.08, 1.05, 1.10)，curveMid (0.50, 0.50, 0.50)；
  blackLift 0.02。
- 颗粒：grainAmp 0.08（重），grainCell 2.5，MIDTONE，grainChroma 0.02；
  暗角 0.50；光晕 0.50/暖 0.9；漏光 0.3。
- 预览：previewTint 0xFFFF9A5C（落日橙），alpha 0.09；previewVignetteAlpha 0.45；
  previewGrainAlpha 0.55。

### 9. NT16 — 冷暖大对比蓝调时刻
- 蓝调时刻：冷暗部 + 暖高光的交叉色调。wbGains (0.96, 1.00, 1.08)，
  saturation 1.10，contrast 1.10。
- 曲线：curveGamma (1.08, 1.00, 0.94)，curveMid (0.54, 0.50, 0.46)
  （R 高光暖、B 暗部冷）；blackLift 0.03。
- 颗粒：grainAmp 0.05，MIDTONE；暗角 0.40；光晕 0.35/暖 0.5；漏光 0。
- 预览：previewTint 0xFF6E8FD8（蓝调蓝），alpha 0.07；previewVignetteAlpha 0.40；
  previewGrainAlpha 0.40。

### 10. CPM35 — 室内暖黄氛围感
- 暖黄、柔、黑场浮：wbGains (1.07, 1.00, 0.90)，saturation 1.08，warmth 0.22，
  contrast 0.92，brightness 0.03。
- 曲线：curveGamma (1.00, 1.00, 0.96)，curveMid (0.54, 0.50, 0.46)；
  blackLift 0.06；filmShoulder true。
- 颗粒：grainAmp 0.05，MIDTONE；暗角 0.35；光晕 0.30/暖 0.85；漏光 0。
- 预览：previewTint 0xFFFFC46B，alpha 0.09；previewVignetteAlpha 0.35；
  previewGrainAlpha 0.40。

### 11. Inst C — 拍立得柔光人像
- 奶油、柔、低反差：saturation 0.95，contrast 0.85，brightness 0.04，
  blackLift 0.08（黑场发灰发奶），whiteScale 0.96。
- soften true；filmShoulder true；curveGamma (1.00, 1.00, 1.00)，
  curveMid (0.52, 0.50, 0.48)。
- 颗粒：grainAmp 0.04，MIDTONE；暗角 0.25；光晕 0.35/暖 0.6；漏光 0.2。
- 预览：previewTint 0xFFFFE8C8（奶油），alpha 0.08；previewVignetteAlpha 0.25；
  previewGrainAlpha 0.35。
- 注意：拍立得白边框不在管线里，以后「边框」功能再加。

### 12. KV88 — 日系静谧清冷感
- 低饱和、冷、静：wbGains (0.97, 1.00, 1.06)，saturation 0.92，contrast 0.90，
  brightness 0.02。
- 曲线：curveGamma (1.04, 1.00, 0.98)，curveMid (0.50, 0.50, 0.50)；
  blackLift 0.05；filmShoulder true。
- 颗粒：grainAmp 0.04，MIDTONE；暗角 0.28；光晕 0.35/暖 0.3（偏冷的光晕，
  KV88 的招牌味道是光晕，这里用通用光晕近似）；漏光 0。
- 预览：previewTint 0xFF9FC4D8（冷灰蓝），alpha 0.06；previewVignetteAlpha 0.28；
  previewGrainAlpha 0.35。

## 选择器里的呈现

- cameraCode = 代号（FXN R / FQS R / CCD R / GRD R / D FunS / DQS / S 67 /
  Classic U / NT16 / CPM35 / Inst C / KV88）。
- cameraTone = 影调小字：富士暖调 / 晴天外景 / Y2K闪光 / 理光蓝绿 /
  柯达高饱和 / 平价一次性 / 美食黄调 / 日落夜景 / 蓝调时刻 / 室内暖黄 /
  拍立得 / 日系清冷。
- id（内部用，决定文件名后缀）：fxnr / fqsr / ccdr / grdr / dfuns / dqs /
  s67 / classicu / nt16 / cpm35 / instc / kv88。
- 顺序（建议）：FXN R、FQS R、CCD R、GRD R、D FunS、DQS、S 67、Classic U、
  NT16、CPM35、Inst C、KV88 排在现有 5 台后面；常用款以后可按使用频率调顺序，
  或做管理页隐藏不用的。

## 实施清单（等出包窗口）

1. FilmLooks 里加 12 个 FilmProfile（按上表），ALL 列表追加。
2. 缩略图：v1.4 待接的 56dp 真实烤图，17 台一起烤（同一张内置参考场景照片）。
3. 构建验证：aapt 包名/版本；选择器 17 张卡片横滑正常；每台拍一张确认影调方向对。
4. 实拍调校：lin 按场景拍样张回来，按台微调（尤其 FXN R、KV88、Classic U 的颗粒与高光）。

## 2026-11-27 晚：先上 3 台（lin 决定）

- lin 让把原来 5 台（K2000/C35/D88/F1/B400）全部删掉，从 12 台里选 3 台放进去。
- 助理选的 3 台（理由：影调拉得最开 + 都是 DAZZ 热门款）：
  1. **FXN R 富士暖调**——暖，富士 NC，小红书顶流；
  2. **CCD R Y2K闪光**——冷白闪光灯人像，和 FXN R 冷暖对照；
  3. **GRD R 理光蓝绿**——冷调绿暗部，静物风景，和前两台都不重。
- CCD R 的基底 = 已按 lin 实拍调校过的 CCD 配方（knee 0.88 / slope 1.5 /
  对比 1.15 / 颗粒 0.03 / 暗角 0.30），不是调校前的旧值（上表 CCD R 一节
  仍写的是旧值，以代码为准）。
- 选择器卡片现在显示卡通抠图（FilmProfile.cartoonResId），不再是原计划
  的 56dp 真实烤图；其余 9 台以后加的时候也按这个办法配卡通图。

## 2026-11-27 晚：12 台全部加齐（lin 22:36 要求，真实影调）

- lin 要求：**12 台全部加进去，影调必须符合该相机真实的影调，再做算法**。
- 做法：先做专项调研（research_notes/dazz-9-cameras-real-tone-20261127-1437/report.md），
  按 DAZZ 用户指南/测评 + 每台模拟的真实胶片/相机的公开色彩特性定影调，
  不抄 DAZZ 的任何代码或 LUT。关键区分点是交叉色调的方向：
  FQS/Superia = 青绿暗部 + 暖高光；Kodak Gold = 暖金高光 + 绿青暗部；
  NT16 = 深蓝暗部 + 炽橙高光；CPM35/Portra = 通体暖黄、暖灰浮黑；
  D FunS 与 DQS 同为一次性，前者艳、后者平褪；S 67 与 CPM35 同为暖黄，
  前者浓、后者淡柔。
- 按调研修正了上表几处（以代码为准）：S 67 暗角 0.35→0.15（中画幅干净）、
  暗部暖灰不发青；Inst C 颗粒 0.04→0.02 且柔焦代颗粒、漏光 0.2→0
  （Instax 是染料扩散不是银盐颗粒）；KV88 光晕 0.35→0（DAZZ 里 KV88 是
  清晰无光晕）；DQS 补 redHot 0.05（Vista 的红要保住）；Classic U 颗粒
  权重改 SHADOW（暗部颗粒最明显）；NT16 颗粒保持轻（不是最重的，Classic U 才是）。
- 实施：FilmLooks.kt 里补齐 9 台（FQS R、D FunS、DQS、S 67、Classic U、
  NT16、CPM35、Inst C、KV88），卡通图 9 张下放到 512px 进 drawable-nodpi；
  选择器顺序按建议顺序（FXN R、FQS R、CCD R、GRD R、D FunS、DQS、S 67、
  Classic U、NT16、CPM35、Inst C、KV88）；选择器高度 48dp→96dp
  （48dp 时影调小字会被裁掉，12 台靠小字区分必须完整显示）。
- **已建成并交付 2026-11-27 22:43**：APK 28,168,013 字节，versionCode 4 /
  versionName 1.3.0。备份：docs/reference/backup-2026-11-27-before-12cams/。
- 注意：DAZZ 没有公开数值参数，这 12 台的算法参数是按描述转成的起点值；
  尤其 D FunS 暗部绿的深浅、S 67 粉调的多少、Inst C 的柔焦程度，
  需要 lin 按场景拍样张回来按台微调。
