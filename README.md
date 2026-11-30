# 词序 Wordfolio

面向雅思和托福备考者的 Android 离线背词工具。手机上一次只练一个义项。新词先学例句，稍后收起释义再回忆。复习时可以点按核对，向左滑「没记住」、向右滑「记住了」，提交前会预览下次复习日期。

[下载最新 APK](https://github.com/ForXd/word-mem/releases/latest) · [交互与排期设计](docs/android-word-learning-plan.md) · [三页操作动图](docs/word-memory-navigation.gif)

## 安装与学习

支持 Android 8.0（API 26）及以上。下载 Release 中的 `wordfolio-版本号.apk` 并按系统提示安装。首次打开时学习记录为空。安装包内置 84 个不同义项，其中雅思 56 个、托福 53 个，两本共享 25 个。可在三页顶部切换词书，词条、例句和学习记录保存在本地。发音使用设备的英文语音引擎。

- 「今日」优先排列已到期且较容易忘记的词，每天最多加入 5 个新词。
- 「词库」支持中英文搜索。点词条时，封面和词名随小卡片展开。返回会收回到刚才的词，保留列表位置。平板在右侧打开详情。
- 「进度」可以选择未来七天中的某一天，查看那天安排的词。点当天的词可以查看详情。切换「没记住／记住了」时，预测曲线、图上的复习标记和下次复习日期一起变化。练习中的自评才会写入学习记录。

三页使用相同的主按钮、选书按钮和图标按钮。开启减少动态效果后，详情与预测直接切换。浏览器演示预置雅思 16 个义项、托福 13 个义项及示例历史，两本共享 5 个义项。[打开浏览器演示](docs/word-memory.html)

## 更新

启动时最多每 24 小时自动检查一次。进入「进度」，点页面底部的「检查应用更新」可随时手动检查。安装包来自本项目的 GitHub 正式 Release。应用核对文件大小、SHA-256、包名、版本和签名，安装由 Android 系统确认。覆盖安装会保留本地学习记录。

## 构建

使用 JDK 21、Android SDK Platform 37 和项目自带的 Gradle Wrapper。调试构建使用 `./gradlew :app:assembleDebug`。Android 宿主使用 Java 和系统 WebView，离线界面来自 [word-memory.html](docs/word-memory.html)。在浏览器直接打开的是带示例历史的设计原型。构建 APK 时会合入 [入门词库](app/src/main/lexicon/words.json)。

正式发布时在 `app/build.gradle.kts` 递增 `versionCode` 和三段式 `versionName`，设置 `WORDFOLIO_KEYSTORE` 与 `WORDFOLIO_STORE_PASSWORD`。使用同一份发布密钥，别名为 `wordfolio`。密钥与密码保存在仓库外。

```sh
./gradlew :app:assembleRelease
python3 scripts/prepare_release.py app/build/outputs/apk/release/app-release.apk 1.0.0 --out app/build/distribution
```

将生成的 APK 和 `update.json` 一起附到与版本对应的正式标签（如 `v1.0.0`）。应用先读取 Releases API；网络故障时可以使用最新 Release 的 `update.json` 获取同一安装包。更新流程参考了 [pocket-live](https://github.com/ForXd/pocket-live)。
