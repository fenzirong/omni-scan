# OmniScan

OmniScan 是一款基于 Jetpack Compose 的 Android 离线文档扫描应用：拍摄或导入图片，自动校正文档边缘、增强画质，再完成文字识别、编辑签名、添加水印、导出 PDF 与工具箱处理。识别、图像处理与数据存储均优先在设备本地完成。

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
MainActivity
  └─ OmniScanNavGraph
       ├─ 文档首页 ─ 文档详情 ─ 页面精修 ─ 重新切边
       ├─ 相机扫描 ─ 切边 ─ ImageEnhancer ─ Room / 文件存储 ─ 文档详情
       │    ├─ 单页 / 连拍
       │    ├─ 证件双面（PageComposer.composeIdCardA4）
       │    └─ 扫码（BarcodeEngine）
       └─ 工具箱 ─ PDF 工具 / 独立扫码页

OmniScanApp
  └─ AppContainer（懒加载单例）
       ├─ FileStorageManager / OmniScanDatabase / ScanRepository
       ├─ OcrEngine / BarcodeEngine
       └─ PdfEngine
```

### 参考的开源架构与组件

本项目的文档检测、增强、识别与 PDF 流程参考了移动扫描类开源项目的常见架构思路——**采集与处理分离、原始图与成品图分离、非破坏性编辑参数、按阶段释放位图与原生资源**——并直接建立在以下成熟开源组件之上：

- [OpenCV](https://github.com/opencv/opencv)：文档四边形检测与透视变换（不可用时回退到 Android Canvas / ColorMatrix）。
- [ML Kit](https://developers.google.com/ml-kit)：端侧中英文文字识别与条码识别（`TextRecognizer`、`BarcodeScanning`）。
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
│   ├── repository/    ScanRepository
│   └── storage/       FileStorageManager
├── engine/
│   ├── cv/            DocumentDetector / ImageEnhancer / PageComposer
│   ├── ocr/           OcrEngine / BarcodeEngine
│   └── pdf/           PdfEngine
└── ui/
    ├── navigation/    NavGraph 与 PendingCaptureHolder
    ├── home/          首页与文档详情
    ├── scanner/       相机扫描与切边
    ├── editor/        页面精修、签名与水印
    ├── tools/         工具箱、PDF 工具与扫码
    └── theme/         Material 3 主题
```

## 权限说明

- `CAMERA`：拍摄文档、证件与扫码。
- `READ_MEDIA_IMAGES` / `READ_EXTERNAL_STORAGE`（Android 12 及以下）：从相册选择待导入图片。
- 应用内扫描件保存在私有目录 `filesDir` 下，不需要写入公共存储。
