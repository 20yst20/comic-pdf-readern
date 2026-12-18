# 漫阅 PDF (ComicPDF Reader)

专为手机看漫画 PDF 打造的轻量级原生安卓阅读器，支持 **条漫无缝滚动** 与 **智能自动裁白边**，**零本地环境安装**，直接通过 GitHub Actions 云端编译生成 APK。

## 核心功能

- **默认条漫无缝滚动**：上下连续滑动、无缝拼接（0 间距），后台自动预加载相邻页，顺滑不闪白。
- **智能自动裁白边（默认开启）**：自动识别并裁切漫画 PDF 四周空白扫描边，画面更大、条漫无接缝白条；阅读页右上角可一键切换开关，设置中支持“标准/强力”两档裁边力度。
- **多种阅读模式**：支持条漫滚动、日漫（从右向左翻页）、普通（从左向右翻页）。
- **便捷导入不占双倍空间**：支持多选 PDF 文件导入、选择整个漫画文件夹批量扫描导入，并支持从手机文件管理器/微信/QQ 直接选择“用 漫阅 PDF 打开”。
- **流畅阅读体验**：双指自由缩放、双击放大/还原、点击上下/左右翻页、音量键翻页、断点续看、屏幕常亮、全屏沉浸模式。

## 网页上传到 GitHub 并自动编译 APK 步骤

1. **创建仓库**：打开 [GitHub](https://github.com/new)，新建一个仓库（例如命名为 `comic-pdf-reader`，公开或私有均可，勾选 **Add a README file** 或保持空仓库均可）。
2. **上传全部源码**：
   - 进入刚建好的仓库页面，点击 **Add file -> Upload files**（如果是空仓库，点击提示中的 **uploading an existing file**）。
   - 打开本机文件夹 `D:\Antigravity\comic-pdf-reader\`，按 `Ctrl + A` 全选里面的所有文件和文件夹（确保包含 `.github`、`app`、`build.gradle.kts`、`settings.gradle.kts`、`gradle.properties` 等），直接拖进 GitHub 网页的上传框。
   - 等待所有文件进度条完成，点击底部绿色按钮 **Commit changes**。
3. **等待云端自动编译**：
   - 点击仓库顶部的 **Actions** 标签页，即可看到 **Build Android APK** 正在运行（约 2~3 分钟）。
   - 若没有自动触发，可点左侧 **Build Android APK** -> 右侧 **Run workflow** 手动触发。
4. **手机下载并安装 APK**：
   - 编译出现绿色对勾后，用安卓手机浏览器打开你的仓库首页，点击右侧/底部的 **Releases** -> **漫阅 PDF 最新版**，直接点击 **`ManYuePDF-v1.0.0.apk`** 下载并安装即可（也可在 Actions 运行详情页底部的 `Artifacts` 中下载）。
