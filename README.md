# 轻存

一款自用的安卓应用。把抖音公开视频分享文案粘贴进来，预览后选择画质，保存到手机相册。支持 Android 10 及以上，兼容浅色、深色和系统主题。

## 安装与使用

1. 在已登录仓库账号的浏览器里打开 [Releases](https://github.com/xxwyy0524/qingcun/releases)，下载 QingCun 开头的 APK，传到手机安装。也可以直接使用本地 out 目录里的签名包。
2. 在抖音中点「分享 → 复制链接」，回到轻存点「粘贴 → 解析视频」。若系统分享菜单提供轻存，也可以直接把文本分享给它。
3. 核对作者和标题，点封面预览。选画质后点「保存无水印视频」。下载支持暂停、继续或取消。请保持应用运行直至显示「已保存到相册」。
4. 视频在 `Movies/轻存/`，封面在 `Pictures/轻存/`。下载记录从系统媒体库读取。删除视频请在系统相册中操作。

## 范围和隐私

- 只处理自有或获准保存的公开视频。无法读取私密、付费或需要登录的作品，不支持图集或直播。
- 使用公开分享页对应的播放版本，不对画面做修补或二次编码。作者嵌入的标志、字幕等仍会保留。若找不到可用播放源，会提示失败。平台规则和分享页格式可能变化，无法保证每条视频均可用。
- 两档请求会按服务器实际返回的文件去重，能读到视频轨道尺寸时按短边标注画质，否则显示请求档位。下载前可预览。链接过期时请重新解析。
- 只在点击粘贴时读取剪贴板。解析、播放和下载直接访问抖音及其媒体服务，没有自建后端、第三方解析服务或登录功能。无需相册全盘读写权限。
- 同一时间保存一条视频。暂停续传需要服务器支持分段请求。系统回收进程后须重新下载，未完成文件不发布到图库。重新安装后，Android 可能不会让应用读取旧安装保存的记录，文件仍可从相册查看。

## 构建

使用 JDK 17、Android SDK Platform 35、Build Tools 35.0.0，设置 JAVA_HOME 和 ANDROID_HOME。项目带有 Gradle 8.10.2 Wrapper。首次构建需要访问 Google Maven、Maven Central 等依赖源。

```powershell
.\gradlew.bat testDebugUnitTest lintDebug assembleDebug
.\package.ps1
```

在 Windows 上运行 package.ps1 会执行单元测试、构建 release APK 并验证签名，输出到 out。已有本地 Gradle 8.10.2 时可运行 `.\package.ps1 -Gradle 'D:\Android\gradle-8.10.2\bin\gradle.bat'`。

首次打包在 Windows 用户目录下的 `.android\qingcun` 创建个人签名文件 personal.p12，密码用当前 Windows 账号的 DPAPI 保护。请妥善保管密钥，换机器前安全备份密钥和相应密码。单独复制 password.dpapi 到另一台机器不能解密。后续覆盖安装需要沿用同一签名。请勿将密钥、密码和真实分享链接提交到仓库。

## 代码结构

- Douyin.kt 处理链接、分享页、受限域名跳转、视频源和画质检测。
- Library.kt 负责 MediaStore 写入、下载进度与分段续传、媒体校验和历史查询。
- SaverModel.kt 管理解析、下载和页面状态。MainActivity.kt 和 Player.kt 提供 Compose 界面与 Media3 播放。
- [测试记录](TESTING.md) 包含验证范围和设备限制。
