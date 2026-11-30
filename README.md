# 词序 Wordfolio

面向雅思和托福备考者的 Android 离线背词工具。一次学一张词卡，点按可查看或收起释义，上滑下一词，下滑回看上一词。想给自己评分时，揭晓后可左滑「没记住」或右滑「记住了」。遗忘曲线会根据自评调整下次复习日期。

[下载最新 APK](https://github.com/ForXd/word-mem/releases/latest) · [交互与排期设计](docs/android-word-learning-plan.md) · [上下滑动演示](docs/word-memory-vertical.gif) · [各页按钮与更新弹窗](docs/word-memory-controls.png)

## 安装与学习

支持 Android 8.0（API 26）及以上。下载 Release 中的 `wordfolio-版本号.apk` 并按系统提示安装。首次打开时学习记录为空。安装包内置雅思 **5,056** 词、托福 **6,977** 词，两书共有 **2,924** 词，合计 **9,109** 个不同词条。共用词在两本书里沿用同一份学习记录。全部词条含音标和中文释义，1,389 个词条附有双语例句。词库收录 ECDICT 对应考试标签的全部词目，并保留 1.0.0 的教学卡片。可在顶部切换词书，词条、例句和学习记录保存在本地。发音使用设备的英文语音引擎。[词典来源与许可](app/src/main/lexicon/NOTICE.txt)

- 「今日」优先排列已到期且较容易忘记的词，每天最多加入 5 个新词。
- 上下浏览可以完成整组练习。回看保留原有进度，未自评的词安排明日再见，原有记忆强度保持不变。
- 「词库」支持全库中英文搜索与分页浏览。点词条时，封面和词名随小卡片展开。返回会收回到刚才的词，保留列表位置。平板在右侧打开详情。
- 「进度」可以选择未来七天中的某一天，查看那天安排的词。点当天的词可以查看详情。切换「没记住／记住了」时，预测曲线、图上的复习标记和下次复习日期一起变化。练习中的自评才会写入学习记录。

- 「设置」提供当前版本、手动检查更新、词库来源和例句署名。

今日、词库、进度、设置与背词页共用按钮样式。开启减少动态效果后，详情与预测直接切换。浏览器演示预置雅思 16 个义项、托福 13 个义项及示例历史，两本共享 5 个义项。[打开浏览器演示](docs/word-memory.html)

## 更新

启动时最多每 24 小时自动检查一次。从 1.0.0 升级时，打开旧版「进度」底部的「检查应用更新」，直接覆盖安装即可。1.1.0 起进入「设置 → 检查应用更新」。安装包来自本项目的 GitHub 正式 Release。应用核对文件大小、SHA-256、包名、版本和签名，安装由 Android 系统确认。覆盖安装会保留本地学习记录。

## 构建

使用 JDK 21、Android SDK Platform 37 和项目自带的 Gradle Wrapper。调试构建使用 `./gradlew :app:assembleDebug`。Android 宿主使用 Java 和系统 WebView，离线界面来自 [word-memory.html](docs/word-memory.html)。在浏览器直接打开的是带示例历史的设计原型。构建 APK 时会合入 [离线词库](app/src/main/lexicon/words.json)。

正式发布时在 `app/build.gradle.kts` 递增 `versionCode` 和三段式 `versionName`，设置 `WORDFOLIO_KEYSTORE` 与 `WORDFOLIO_STORE_PASSWORD`。使用同一份发布密钥，别名为 `wordfolio`。密钥与密码保存在仓库外。

```sh
./gradlew :app:assembleRelease
python3 scripts/prepare_release.py app/build/outputs/apk/release/app-release.apk 1.1.0 --out app/build/distribution
```

将生成的 APK 和 `update.json` 一起附到与版本对应的正式标签（如 `v1.1.0`）。应用先读取 Releases API；网络故障时可以使用最新 Release 的 `update.json` 获取同一安装包。更新流程参考了 [pocket-live](https://github.com/ForXd/pocket-live)。
