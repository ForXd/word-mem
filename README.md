# 词序 Wordfolio

面向考试备考、医学英语和多语种学习的 Android 离线背词工具。打开即进入当前词书的学习卡，未完成的练习会回到上次那张。点按可查看或收起释义，上滑下一词，下滑回看上一词。想给自己评分时，揭晓后可左滑「没记住」或右滑「记住了」。遗忘曲线会根据自评调整下次复习日期。

[下载最新 APK](https://github.com/ForXd/word-mem/releases/latest) · [交互与排期设计](docs/android-word-learning-plan.md) · [启动词卡和短测结果](docs/word-memory-quick-start.png) · [上下滑动演示](docs/word-memory-vertical.gif) · [各页按钮与更新弹窗](docs/word-memory-controls.png)

## 安装与学习

支持 Android 8.0（API 26）及以上。下载 Release 中的 APK 并按系统提示安装。在**学习页顶部**点当前词书名即可选书，「设置 → 当前词书」也可以切换。每本书分别保存摸底结果、学习模式和未完成的题目。

### 摸底与练习

1. 打开 App 即可上滑学习、下滑回看。点顶部的词书名切换词书。点「更多」可以查词、查看今日计划与进度，或进入设置。
2. 想找学习起点时，打开「更多 → 词汇摸底 → 开始短测」。每轮从当前词书抽取最多 12 个词，可中途离开后续答。结果分别显示本轮的会、不会和不确定。
3. 点「练习薄弱词」专练已确认不熟的词。点「学推荐新词」会优先复习到期词，再从抽样中较不熟悉的部分推荐未学词。未测词保持原状，可以按需再抽一轮或重测某个词。

### 离线词书

| 分类 | 词书及收录量 |
| --- | --- |
| 英语考试 | 雅思 5,056、托福 6,977，两书共有 2,924 词 |
| 医学与临床研究 | 医学文献 161、医学职场 135、临床试验 GCP 174、FDA 指南 218 |
| 日语、法语、西班牙语 | 每种语言的 B1 收录 176 词、B2 收录 191 词，三语合计 1,101 条词与搭配 |

医学词书按文献阅读、职场沟通、试验质量管理和监管文件阅读选编。三种语言的 B1、B2 词书按该层级常见任务选词。词条配中文释义，日语附假名读音。[英语考试词来源](app/src/main/lexicon/NOTICE.txt) · [医学词书来源](app/src/main/lexicon/specialist-NOTICE.txt) · [多语种分级说明](app/src/main/lexicon/languages-NOTICE.txt)

### 单词发音

点词卡或词条详情上的喇叭，优先播放与词条、口音匹配的 Wikimedia Commons 真人录音。英语默认美音，可在「更多 → 设置 → 发音」切换英音或美音。偏好会保存在本机，日语、法语和西班牙语继续使用各自的语言。

部分录音随 APK 安装，其余在第一次播放时下载，缓存后可离线重听。没有匹配录音、离线且没有缓存或音频无法播放时，应用会请求手机系统朗读。设置里的「录音来源与署名」可以按词查看作者、原始文件及许可。

1.4.0 可匹配 6,365 条真人录音，其中美音 5,285 条、英音 702 条、法语 207 条、西班牙语 136 条、日语 35 条。安装包内置 43 条，可以离线用 **schedule** 或 **convey** 试听两种英语口音。医学和 GCP 专业短语的录音较少，更常使用系统朗读。

仓库内附[录音索引及逐条署名](app/src/main/assets/pronunciation/recordings.tsv)。维护词库时可运行 `python3 scripts/import_pronunciations.py --cache /tmp/wordfolio-pronunciation`，重新匹配 Wiktionary 词条和 Wikimedia Commons 文件。

- 「今日」优先排列已到期且较容易忘记的词，每天最多加入 5 个新词。
- 上下浏览可以完成整组练习。回看保留原有进度，未自评的词安排明日再见，原有记忆强度保持不变。
- 「词库」支持全库中英文搜索与分页浏览。点词条时，封面和词名随小卡片展开。返回会收回到刚才的词，保留列表位置。平板在右侧打开详情。
- 「进度」可以选择未来七天中的某一天，查看那天安排的词。点当天的词可以查看详情。切换「没记住／记住了」时，预测曲线、图上的复习标记和下次复习日期一起变化。练习中的自评才会写入学习记录。

- 「设置」提供当前版本、手动检查更新、词库来源和例句署名。

今日、词库、进度、设置与背词页共用按钮样式。开启减少动态效果后，详情与预测直接切换。浏览器演示内置各词书的少量样词和英语示例历史。[打开浏览器演示](docs/word-memory.html)

## 更新

启动时最多每 24 小时在后台检查一次。发现新版本会显示在设置里，可以在练习结束后再更新。从 1.0.0 升级时，打开旧版「进度」底部的「检查应用更新」，直接覆盖安装即可。1.1.0 起进入「设置 → 检查应用更新」。1.3.0 的设置入口位于词卡右上角「更多」。安装包来自本项目的 GitHub 正式 Release。应用核对文件大小、SHA-256、包名、版本和签名，安装由 Android 系统确认。覆盖安装会保留本地学习记录。

从 1.3.1 起，下载中断时应用会从 GitHub 自动重试一次。若收到网页或服务器拒绝访问，弹窗会显示出错的域名，可以点「重新下载」或打开对应版本的「发布页」。旧版如遇到同样的问题，也可通过 GitHub Release 下载 APK，直接覆盖安装。

## 构建

使用 JDK 21、Android SDK Platform 37 和项目自带的 Gradle Wrapper。调试构建使用 `./gradlew :app:assembleDebug`。Android 宿主使用 Java 和系统 WebView，离线界面来自 [word-memory.html](docs/word-memory.html)。在浏览器直接打开的是带示例历史的设计原型。构建 APK 时会合入全部离线词书。[词库文件](app/src/main/lexicon)

正式发布时在 `app/build.gradle.kts` 递增 `versionCode` 和三段式 `versionName`，设置 `WORDFOLIO_KEYSTORE` 与 `WORDFOLIO_STORE_PASSWORD`。使用同一份发布密钥，别名为 `wordfolio`。密钥与密码保存在仓库外。

```sh
./gradlew :app:assembleRelease
python3 scripts/prepare_release.py app/build/outputs/apk/release/app-release.apk 1.4.0 --out app/build/distribution
```

将生成的 APK 和 `update.json` 一起附到与版本对应的正式标签（如 `v1.4.0`）。应用先读取 Releases API，网络故障时可以使用最新 Release 的 `update.json` 获取同一安装包。更新流程参考了 [pocket-live](https://github.com/ForXd/pocket-live)。
