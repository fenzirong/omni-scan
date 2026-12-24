# OmniScan v2.0

OmniScan 是一款基于 Jetpack Compose 的 Android 离线文档扫描应用：拍摄或导入图片，自动校正文档边缘、增强画质，再完成文字识别、编辑签名、添加水印、导出 PDF，并提供覆盖扫描、Office 转换、PDF 高阶处理与智能证件照的全能工具箱。识别、图像处理与数据存储均在设备本地完成，无需上传云端。

## v2.0 新增功能

- **智能进阶扫描**
  - **试卷去手写**：自动擦除试卷上的手写笔迹（彩色笔迹 / 铅笔等多种模式 + 强度调节），左右拖动分割线对比原图与擦除结果，可保存为扫描文档或分享图片。
  - **书籍双页拆分**：自动定位书本中缝，支持拖动微调中缝位置与去影开关，一键拆分为左右两页并保存为双页文档。
  - **智能拍图计数**：自动识别图片中的可计数物体，点击画布可手动增删标点、撤销与清零，一键导出带编号的标注图并分享。
  - **智能证件照制作**：离线 AI 抠图换底色，内置 7 种标准证件照尺寸，可一键生成 6 寸冲印排版并保存为文档。
- **Office 转换**
  - **拍图 / 文档转 Word**：对相册图片或应用内扫描文档做中英文 OCR，校对标题与正文后导出可编辑的 `.docx`，可选嵌入扫描原图。
  - **表格识别转 Excel**：从 OCR 结果还原二维表格，在可滚动表格中校对单元格、增删行，导出带 UTF-8 BOM 的 `.csv`，Excel / WPS 可直接打开。
- **PDF 高阶工具**
  - **PDF 压缩瘦身**：高清 / 均衡 / 极限三档压缩等级，逐页进度提示，压缩前后体积对比，一键分享。
  - **PDF 解密去密码**：输入原密码解除加密与编辑 / 打印限制，输出无密码 PDF。
  - **PDF 加页码与水印**：支持多种页码样式（`1 / N`、`- 1 -` 等）与平铺 / 居中文字水印，自动适配页面旋转。
- **设置中心**（工具箱右上角齿轮进入）
  - 外观主题：跟随系统 / 浅色 / 深色。
  - 扫描与导出默认值：默认滤镜、PDF 页面尺寸、JPEG 质量。
  - PIN 应用锁：4 位数字 PIN（仅保存加盐 SHA-256 摘要，明文不落盘），启动时全屏解锁覆盖层。
  - 存储管理：统计扫描图 / 导出 / 缓存占用，一键清理导出与缓存。
  - 本地备份：将全部文档页面按文档名打包为 ZIP（含 `manifest.json`），可直接分享或保存。

## 功能特性

- **多种采集方式**：单页拍摄、连续批量扫描、证件双面 A4 拼合、相机扫码，以及相册图片导入。
- **文档处理**：四角透视校正、六种扫描滤镜、亮度 / 对比度调整、旋转、重新切边。
- **页面精修**：手写签名与签名库、可拖拽签名章、防盗用水印、荧光笔 / 画笔 / 马赛克标注。
- **文字与导出**：中英文 OCR、可搜索 OCR 文本、带密码与水印的 PDF、PDF OCR 文本层、高清 JPG、长图和 TXT 导出。
- **文档管理**：文件夹、标签、置顶、搜索、多选移动、删除与文档合并；Room 本地持久化。
- **PDF 与扫码工具箱**：图片转 PDF、PDF 合并 / 拆分 / 加密、PDF 转扫描文档、长图拼接，以及独立二维码 / 条形码扫描。
- **系统入口**：支持从其他应用分享单张或多张图片导入，也支持 `com.omniscan.app.action.SCAN_TO_PDF` 直接进入扫描。

## 技术架构

应用采用单 Activity + 导航图 + 页面 ViewModel + 仓库 / 本地引擎的分层结构：

```text
MainActivity（主题模式 + 应用锁覆盖层）
  └─ OmniScanTheme(darkTheme = 按 ThemeMode 计算)
       └─ Box
            ├─ OmniScanNavGraph
            │    ├─ 文档首页 ─ 文档详情 ─ 页面精修 ─ 重新切边
            │    ├─ 相机扫描 ─ 切边 ─ ImageEnhancer ─ Room / 文件存储 ─ 文档详情
            │    │    ├─ 单页 / 连拍
            │    │    ├─ 证件双面（PageComposer.composeIdCardA4）
            │    │    └─ 扫码（BarcodeEngine）
            │    └─ 工具箱（设置入口 + 分组工具卡片）
            │         ├─ 扫描工具：证件双面 / 连续批量 / 图片转 PDF / 扫码
            │         ├─ 智能进阶扫描：exam_eraser / book_split / smart_counter / id_photo
            │         ├─ Office 转换：office_convert/{TO_WORD|TO_EXCEL}
            │         ├─ PDF 工具箱：pdf-tools/{mode}
            │         ├─ PDF 高阶工具：pdf_advanced/{COMPRESS|DECRYPT|PAGE_NUM_WATERMARK}
            │         ├─ 文字与实用工具：OCR / 长图拼接
            │         └─ 设置中心：settings
            └─ AppLockOverlay（appLockEnabled && hasPinSet && 未解锁时置顶叠加）

OmniScanApp
  └─ AppContainer（懒加载单例）
       ├─ FileStorageManager / OmniScanDatabase / ScanRepository
       ├─ OcrEngine / BarcodeEngine
       ├─ PdfEngine / PdfAdvancedEngine
       ├─ AdvancedScannerEngine / OfficeExportEngine / IdPhotoEngine
       └─ AppSettingsManager（主题、默认值、PIN 应用锁、存储与备份）
```

### 参考的开源架构与组件

本项目的文档检测、增强、识别与 PDF 流程参考了移动扫描类开源项目的常见架构思路——**采集与处理分离、原始图与成品图分离、非破坏性编辑参数、按阶段释放位图与原生资源**——并直接建立在以下成熟开源组件之上：

- [OpenCV](https://github.com/opencv/opencv)：文档四边形检测与透视变换（不可用时回退到 Android Canvas / ColorMatrix）。
- [ML Kit](https://developers.google.com/ml-kit)：端侧中英文文字识别、条码识别与离线人像分割（`TextRecognizer`、`BarcodeScanning`、`Segmentation`）。
- [PDFBox-Android](https://github.com/TomRoush/PdfBox-Android)：PDF 写入、加密、合并、拆分与 OCR 文本层；页面预览优先使用系统 `PdfRenderer`。
- [CameraX](https://developer.android.com/media/camera/camerax) 与 [Jetpack Compose](https://developer.android.com/develop/ui/compose)：相机预览 / 分析 / 拍摄与声明式界面。
- [Room](https://developer.android.com/training/data-storage/room)、[Coil](https://github.com/coil-kt/coil) 与 [Kotlin Coroutines](https://github.com/Kotlin/kotlinx.coroutines)：本地数据、图片加载与异步任务。

应用层业务代码为本项目独立实现，未复制上述项目的源码。

## GitHub Actions 构建与 APK 下载

仓库内置 [Android CI](.github/workflows/android.yml)，在 `push`、`pull_request` 和手动触发时执行：

1. 使用 Temurin JDK 17；
2. 通过 `gradle/actions/setup-gradle` 安装 Gradle 8.11.1（仓库不提交 `gradle-wrapper.jar`）；
3. 在同一次运行中执行 `assembleDebug` 与 `assembleRelease`；
4. 分别上传 Debug APK 与 Release APK 两个构建产物，保留 14 天。

Release 构建默认回退到 Debug 签名，用于 CI 直接产出可安装包；如需正式发布签名，在仓库 Secrets 中配置 `OMNISCAN_RELEASE_STORE_FILE`、`OMNISCAN_RELEASE_STORE_PASSWORD`、`OMNISCAN_RELEASE_KEY_ALIAS`、`OMNISCAN_RELEASE_KEY_PASSWORD`，构建脚本会自动切换。

### 下载步骤

1. 打开 GitHub 仓库的 **Actions** 页面，选择最新的 **Android CI** 运行记录。
2. 在页面底部 **Artifacts** 区域下载：
   - `omniscan-debug-apk`：调试包，可直接安装验证；
   - `omniscan-release-apk`：经 R8 压缩的发布包（未配置 Secrets 时使用 Debug 签名）。
3. 解压 ZIP 后安装其中的 `.apk` 文件。首次安装需在系统设置中允许当前文件管理器或浏览器“安装未知应用”。

也可以在已登录 GitHub CLI 的机器上下载：

```bash
gh run download --repo <OWNER>/<REPO> --name omniscan-debug-apk
gh run download --repo <OWNER>/<REPO> --name omniscan-release-apk
```

## 项目结构

```text
app/src/main/java/com/omniscan/app/
├── MainActivity.kt / OmniScanApp.kt / AppContainer.kt
├── data/
│   ├── model/         领域模型
│   ├── db/            Room 实体、DAO、数据库
│   ├── prefs/         AppSettingsManager（主题、默认值、PIN 锁、备份）
│   ├── repository/    ScanRepository
│   └── storage/       FileStorageManager
├── engine/
│   ├── cv/            DocumentDetector / ImageEnhancer / PageComposer
│   │                  AdvancedScannerEngine / IdPhotoEngine
│   ├── ocr/           OcrEngine / BarcodeEngine
│   ├── office/        OfficeExportEngine（.docx / .csv）
│   └── pdf/           PdfEngine / PdfAdvancedEngine
└── ui/
    ├── navigation/    NavGraph 与 PendingCaptureHolder
    ├── home/          首页与文档详情
    ├── scanner/       相机扫描与切边
    ├── editor/        页面精修、签名与水印
    ├── settings/      SettingsScreen 与 AppLockOverlay
    ├── tools/         工具箱、PDF 工具、智能进阶扫描、Office 转换与证件照
    └── theme/         Material 3 主题
```

## 版本信息

- 当前版本：`2.0.0`（`versionCode = 2`）
- `minSdk = 26`，`targetSdk = 35`，`compileSdk = 35`

## 权限说明

- `CAMERA`：拍摄文档、证件与扫码。
- `READ_MEDIA_IMAGES` / `READ_EXTERNAL_STORAGE`（Android 12 及以下）：从相册选择待导入图片。
- 应用内扫描件保存在私有目录 `filesDir` 下，不需要写入公共存储。
