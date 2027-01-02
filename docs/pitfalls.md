# 踩坑记录

记录鑫乐关心·月记从 v1.2.7 到 v1.5.6 开发过程中踩过的雷、原因与以后要守的规矩。
改版、换主题、动 WebView 设置、动发布流程之前，先过一遍对应章节。

> 一句话原则：**数据不能丢，签名不能变；桌面浏览器正常不等于 Android WebView 正常；颜色和高度都按最坏情况留预算；发版只认 `version.env` + tag。**

---

## 一、数据与签名（不可逆的雷）

### 1. 卸载应用 = 清空全部记录

- 数据存在 `localStorage` + 应用私有目录镜像里，`allowBackup=false`（刻意关闭系统云备份，记录只留本机），卸载或清除应用数据即全部丢失。
- 应对：所有下载入口、关于页、Release 说明都固定写「**直接覆盖安装，不要先卸载**」；换机/清数据前用应用内「导出备份」存 JSON，到新设备「导入备份」恢复。
- 备份里不含 DeepSeek API Key 与 AI 缓存结果，换机后需重新填一次 Key。

### 2. WebView 的本地存储可能会丢

- 现象：清缓存、系统回收 WebView 数据后，`localStorage` 可能为空。
- 四层兜底，缺一不可：
  1. **origin 恒定**为 `https://localhost/`（`MainActivity.APP_ORIGIN`）——origin 一变，`localStorage` 就等于换了一份存储；
  2. `boot.js` 包装 `Storage.prototype.setItem`，每次写 `yueji.v1` 同步调 `YuejiBridge.writeMirror` 双写到 `filesDir/yueji/mirror.json`；
  3. `MirrorStore` 写入前把上一版轮转成 `snapshot-1..3`，主文件损坏时依次回退；并用 `isPlausible`（长度 > 10 且以 `{` 开头、`}` 结尾）拒绝空/损坏内容，内容未变不轮转；
  4. 启动时 `PageInjector.inject` 把镜像 JSON 内联注入到 `</head>` 之前，`boot.js` 先于业务脚本恢复，恢复不依赖 Bridge 调用时序。
- 回归：`tests/verify.py` 用真实 `PageInjector` 生成页面，覆盖「首次安装 / 覆盖安装 / WebView 存储丢失后从镜像恢复 / 双写 / 特殊字符注入」。
- 相关文件：`app/java/com/xinle/care/MainActivity.java`、`MirrorStore.java`、`PageInjector.java`、`app/assets/boot.js`。

### 3. 把 JSON 注入 HTML 必须转义

- 现象：备注里写 `</script>`、单双引号或反斜杠，会提前闭合脚本标签、截断数据甚至造成注入。
- 做法：`PageInjector.jsLiteral` 转义 `\` `'` `"`、`\n` `\r` `\t`、控制字符，以及 `<` `>` `&`（用 `\u003C` 等 Unicode 转义，避免出现字面量 `</script>`）。
- 注入位置固定：`charset` 声明之后、`</head>` 之前、业务脚本之前；`verify.py` 的 E 场景用恶意备注做回归。

### 4. 签名密钥：丢了就发不出升级包

- 换密钥 = 老用户无法覆盖安装，只能卸载重装，等于丢数据。
- `keystore/` 只存本地、不入库（`.gitignore`），仓库只公开证书指纹供核对；README 里写明 `apksigner verify --print-certs` 的预期 SHA-256。
- `build.sh`：本地首次构建才会随机生成密钥并写 `keystore.properties`；**CI 环境（`YUEJI_REQUIRE_EXISTING_KEY=1`）缺密钥直接失败**，绝不悄悄生成新密钥。
- 发布工作流构建后自动校验指纹，不一致不发。

### 5. CI Secrets 名字要对齐，密码要拆开

- 现象：workflow 引用 `KEYSTORE_B64` / `KEYSTORE_PASSWORD`，仓库里实际配的是 `XINLE_*` 前缀，构建直接失败；且 store 密码与 key 密码被当成同一个。
- 做法：统一为 `XINLE_KEYSTORE_B64` / `XINLE_STORE_PASS` / `XINLE_KEY_PASS` / `XINLE_KEY_ALIAS`，缺任意一个在第一步就报错退出（提交 `4a1d36a`）。
- 改 Secret 名时要同步 README 和工作流两处。

### 6. 备份导入要兼容旧结构

- 导入 v1 备份时没有 `ai` 字段要兜底；旧版只勾了「痛经」没存 `painLevel` 的记录，读取时按 `painLevel=3` 兼容。
- `loadState` 对每个字段做类型校验与范围钳制（周期 20–45、经期 2–10、提醒 0–14 等），损坏数据不应把应用带崩。

---

## 二、Android WebView 特有的坑

### 7. 原生 `confirm` 弹窗不能留

WebView 原生弹窗顶部会带「网址为…」字样且样式不可控，v1.2.7 起全部改为应用内自绘确认框（`.cf-mask` / `.cf-*`）；`alert` 同理不再使用。

### 8. 文件选择器与下载都要自己接

- WebView 默认不打开系统文件选择器：`onShowFileChooser` 里按 `accept` 是否含 `image/` 分出「选背景图片」与「选备份 JSON」两套 Intent；新回调到来前先把上一个 `fileCallback` 置空回传 `null`，防止回调泄漏。
- WebView 不处理 `blob:` 下载：`boot.js` 拦截 `URL.createObjectURL`，遇到 `application/json` 的 Blob 时用 `FileReader` 读出文本交给 `YuejiBridge.saveBackup` 由原生写文件；浏览器里没有 Bridge 时自动跳过，不影响网页版使用。
- 原生 `BackupProvider` 不对外暴露，只在带临时授权的情况下供「打开备份」读取刚导出的文件。

### 9. `env(safe-area-inset-*)` 在 WebView 里常取不到值

- 现象：沉浸式（状态栏/导航栏透明、内容延伸到屏幕边缘）下，页面内容被系统栏挡住。
- 做法：`MainActivity` 读取真实 `status_bar_height` / `navigation_bar_height`，注入 CSS 变量 `--sbh` / `--nbh`；页面用 `max(env(safe-area-inset-top), var(--sbh, 0px))` 取较大者，`#app` 与固定底栏都这样处理。

### 10. 固定毛玻璃底栏 + 位移动画 = 下沉闪烁（反复踩了三次）

- 现象：点底栏切页时，整条 `backdrop-filter` 底栏会下沉抖动一下 / 闪一帧。
- 原因：页面内容只要做 `translate` / `scale` 动画或平滑滚动，Android WebView 的合成层会让固定毛玻璃层 `backdrop-filter` 采样错位一帧。
- 三次修复：
  - `0e77327`：去掉 tab 按压缩放与图标弹跳，切页的 `scrollTo` 从 `smooth` 改为直接跳回顶部；
  - `3133ba0`：底栏点击彻底静态，去掉按压底色、缩放与定位 `transform`；
  - `bd26c29`：切页与入场动画由「位移 + 淡入」改为**纯透明度淡入**，`stagger` 子项也不再位移。
- 规矩：**整页 / 滚动容器永远不要加 `transform` 动画**；要动只动 `opacity` 或页面内部元素；别让有 `transform` 的元素长期停在固定毛玻璃层正下方。

### 11. DOM 重建 = 闪烁 + 动画重播

- 选日期只切选中态 class，不重建整月网格（否则 `cellIn` 入场动画重播、整月闪一下）；
- 页面入场动画每页只播一次（`visitedPages`），切回不重播；
- 记录卡（流量 / 痛经 / 心情）的 5 个按钮**只创建一次**，之后只改 `aria-checked` / `data-on` 和滑块 `--x` / `--w`；
- 数据变化后不立刻重算统计，只置 `statsDirty`，切到统计页时静默重绘，避免图表动画重播；
- 备注回填仅在值变化时写 `input.value`，避免重写打断光标。

### 12. 中文输入法组合期间不要落盘

- 现象：拼音还没选词就写 `state` 或重填输入框，会吞字 / 打断组合。
- 做法：`compositionstart` / `compositionend` 标记，输入防抖 220ms 再保存，切日期、切页前 `flushNote()` 立即写入；`compositionend` 后再走一次防抖保存。

---

## 三、设计系统与界面改版

### 13. 大改视觉最容易丢状态语义

v1.4.0 全面重做界面时把卵泡期 / 黄体期底色改丢，v1.4.1 才补回并补全六项图例。
改版清单必须逐一过状态：经期、预计经期、易孕期、排卵日、卵泡期、黄体期、今天、选中、经期结束标记、过去/未来日期。

### 14. 主色系与日历色系必须彻底解耦

- 现象：切主色系会把日历页配色一起改回去。
- 做法（`3b2039f`）：日历所有颜色都有自己的 `--cal-*` 令牌，连 `ink`、`shadow`、今天描边、结束标记都不引用 `--ui-primary*`；主色系只换 `--ui-primary*`，互不影响。
- 新增依赖主色的样式时，问一句：这是「主色」还是「日历语义色」？后者一律走 `--cal-*`。

### 15. 每种底色都要配自己的文字色，对比度反复改

- 教训链：v1.5.0 统一加深校色 → v1.5.1 发现卵泡 `#f4fbf8` / 黄体 `#fff8f1` 几乎分不出，重配为薄荷/暖杏并加深未来日期灰字 → v1.5.2 把主色调回图标同款亮粉。
- 约定：正文对比 ≥ 4.5:1，图形/图标 ≥ 3:1；每个色系必须自带 `--*-ink` 文字色，别让白字或灰字直接落在浅色底上。
- 主色分三种用途、各用独立令牌：填充渐变（`#FF95B3 → #FF7696`）、渐变上的字/图标（`#5A0F2A`）、白底/浅粉底小字与链接（`#C9255F`）；图形线条用图标粉 `#EB4C7E`。
- 深色不是把浅色反过来：5 套主色 × 3 套日历色共 15 种组合，加上壁纸态，至少抽查主色 × 日历色交叉组合再发版。

### 16. 壁纸 / 深色态要逐块补，容易漏

- 现象：开启壁纸透明后，洞察页卡片、首页提示条、备注输入框、旧分析提示等接连出现「不透明白块 / 文字糊掉」。
- 做法：壁纸态下列「必须跟随透明与模糊」的清单（卡片、洞察、提示条、记录卡轨道与备注输入、关于页…），新加卡片时同步补 `body.bg-custom .xxx` 规则和 `html[data-mode="dark"]` 覆盖；备注输入单独给柔白底并加深文字与占位符。
- 每次新增 UI 都检查两件事：深色下是否可读、壁纸下是否跟随毛玻璃。

### 17. 记录卡改版：控件变体必须同时算高度（v1.5.5 → v1.5.6）

- 现象：v1.5.5 把流量 / 痛经 / 心情改成「上排档位文字 + 下排整行 5 格分段条」，单项行高 103px，三行 309px，记录卡整卡约 477px，日历下面被顶掉半屏；v1.5.6 改回单行（左侧图标 + 名称，右侧 5 格分段条），单项 55px，三行 165px，整卡 333px。
- 原因：
  1. 整行分段条必然独占一行；
  2. 档位文字胶囊和分段控件高亮说的是同一件事，纯重复，每个字段还多占 ~33px；
  3. 行内 padding 从 10px 提到 13px，又悄悄多了 ~18px。
- 规矩：
  - 评估控件改版时同时量四个数：**单项行高、三项合计、整卡高度、窄屏（320px）是否横向溢出**；
  - 选中态自己能说清楚的，不再加文字标签；
  - 能用单行放下的，不要为了「更好点」拆两行；点击热区用 `::after` 扩展即可（`inset: -8px`）；
  - 改完用 Playwright 在 390 / 360 / 320 三个宽度实测并截图，别只凭 CSS 估算。
- 附：`placeSegPill` 依赖元素 `offsetLeft` / `offsetWidth`，页面隐藏时两者为 0，所以 `switchPage` 里要用 `requestAnimationFrame` 再定位一次，并监听 `resize`；滑块只改 CSS 变量，不重建 DOM。

---

## 四、发布工程

### 18. 版本号单一来源

- 版本只写在 `version.env` 的 `VERSION_CODE` / `VERSION_NAME`；`build.sh` 默认读它，也可用同名环境变量临时覆盖；
- 发布工作流第一步就校验 tag 必须等于 `v${VERSION_NAME}`，不一致直接失败；
- **`VERSION_CODE` 只能单调递增，不能回退**（同一 versionCode 不能装两个不同包，回退会导致无法覆盖安装）。

### 19. dev 测试包（Dev Test APK）

- 触发：`dev` 分支每次推送，或手动 `workflow_dispatch`；
- 与正式包同签名、同 `versionCode`，版本名追加 `-dev.<run>`；不写 `version.env`、不打 `v*` tag、不动正式 Release；
- 产物挂在滚动预发布 `dev-latest`，文件名固定 `xinle-care-dev-latest.apk`，每次构建覆盖更新；同时上传 Actions artifact；
- 坑 1：工作流传给 `build.sh` 的环境变量必须叫 `VERSION_CODE` / `VERSION_NAME`，曾写成 `VC` / `VN` 导致测试包白跑（`6379694`）；
- 坑 2：`dev` 分支的 `version.env` 不会跟着 `main` 的 release 提交走，所以 dev 测试包版本名可能显示旧基数（例如 `1.5.4-dev.16`），不是构建错了；
- 坑 3：`dev-latest` 是 **prerelease**，仓库首页 Releases 只显示最新正式版，`/releases` 列表里也容易被折叠——固定入口是 `https://github.com/qqq80/xinle-care/releases/tag/dev-latest`，展开 Assets 下载。

### 20. 发版步骤（v1.5.6 实测流程）

1. 把要发的提交合到 `main`（`git merge dev`，或像 v1.5.6 一样 cherry-pick）；
2. 改 `version.env`：`VERSION_CODE` +1，`VERSION_NAME` 同步；
3. 写 `release-notes/v{N}.md`，沿用「修复 / 优化 / 升级」结构，末尾带「直接覆盖安装即可…签名指纹不变」；
4. 提交 `release: vX.Y.Z`，推送 `main`；
5. `git tag -a vX.Y.Z -m "vX.Y.Z" && git push origin vX.Y.Z`，Release APK 工作流自动构建、校验指纹、建 Release 并挂 `xinle-care-vX.Y.Z.apk`；
6. 核对 Release 资产名与大小，可下载解包确认 `assets/yueji.html` 是目标版本；把安装包同步给用户/存档。
- 本地出包同样可以：`./build.sh`，再用 `apksigner verify --print-certs` 核对指纹。

### 21. 发布说明和 README 要同步

- 每个版本的改动在 `release-notes/v*.md` 留档，Release 正文与之保持一致；
- 版本相关数字（当前 versionCode、示例 APK 名）散落在 README 时容易过期，改版本号时顺手搜一遍；
- 许可与致谢（vela-ui、GSAP、random-js、canvas-confetti 等）只在关于页与 LICENSE 里写一次，改动依赖时同步。

---

## 附：文件与坑位对照

| 文件 | 相关条目 |
|---|---|
| `app/java/com/xinle/care/MainActivity.java` | 2、8、9 |
| `app/java/com/xinle/care/MirrorStore.java` | 2 |
| `app/java/com/xinle/care/PageInjector.java` | 2、3 |
| `app/java/com/xinle/care/RemindReceiver.java` | 6（读取镜像数据）、通知权限 |
| `app/assets/boot.js` | 2、8 |
| `app/assets/yueji.html` | 7、10、11、12、13、14、15、16、17 |
| `tests/verify.py` | 2、3、6 |
| `build.sh` | 4、18 |
| `.github/workflows/release.yml` | 4、5、18、20 |
| `.github/workflows/dev-build.yml` | 19 |
| `version.env` | 18、20 |

## 附：每次发版前快速自检

- [ ] `python3 tests/verify.py` 全绿
- [ ] 390 / 360 / 320 宽度目检，无横向溢出；改动涉及高度时量过整卡高度
- [ ] 浅色、深色、壁纸三态过一遍新改的卡片
- [ ] `version.env` 已改且 `VERSION_CODE` 递增，`release-notes/v{N}.md` 已写
- [ ] tag 与 `VERSION_NAME` 一致
- [ ] Release 产物的文件名、大小、包内页面内容核对过
