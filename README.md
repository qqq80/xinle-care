# 鑫乐关心 · 月记

个人经期记录 Android 应用。纯原生 WebView 壳 + 单文件 HTML，无 Gradle、无第三方依赖，离线可用。

## 下载安装

- 最新安装包：打开 [Releases](https://github.com/qqq80/xinle-care/releases/latest) → 下载 `xinle-care-v{版本}.apk`（约 130 KB）
- 系统要求：Android 8.0 及以上（minSdk 26，targetSdk 34）
- 首次安装需在系统设置里允许「安装未知来源应用」
- **升级请直接覆盖安装，不要先卸载旧版** —— 卸载会清掉本机的经期记录
- 换手机或清数据之前：应用内「我的 → 导出备份」存一份 JSON，到新设备「导入备份」恢复（DeepSeek API Key 不会写进备份，需重新填一次）

权限只用三项：联网（仅「洞察」页点生成分析时调用 DeepSeek，其余全部离线）、通知（经期提醒）、开机自启（重启后恢复提醒）。应用关闭了系统云备份（`allowBackup=false`），记录只留在本机。

## 功能

- 日历记录经期、痛经程度（5 档）、流量（4 档）
- 周期预测、统计与趋势图
- AI 摘要分析（OpenAI 兼容接口，适配 DeepSeek）
- 本地存储 + 镜像双写 + 备份恢复
- 桌面提醒与备份导出
- 自定义背景图（6 套柔和预设 + 相册自选，可调取景、壁纸模糊/压暗、卡片不透明度/模糊，换图与切换带淡入淡出）
- 「我的」页二级菜单（预测设置 / 背景图 / 数据管理 / 关于月记）
- 界面视觉：中性灰白底 + 应用图标同款玫红强调，大圆角卡片、毛玻璃胶囊导航、统一超大页头
- 动效与无障碍：切页按方向滑入、底栏指示器弹性滑动、按钮按压反馈；键盘焦点环、跟随系统「减弱动态效果」、正文小字不小于 12px

## 校验安装包签名

每个正式版都用同一把签名密钥签署，升级能否覆盖安装取决于此。下载 APK 后可以用 Android SDK 的 `apksigner` 核对证书指纹：

```bash
apksigner verify --print-certs xinle-care-v1.5.2.apk
```

对得上的证书 SHA-256 指纹应是：

```
72:F9:C9:D7:DA:98:69:3E:54:9C:70:2F:AE:2D:07:DE:63:63:42:D8:DA:F2:EE:BB:7E:D8:EC:87:11:82:A2:EF
```

证书主题 `CN=Xinle Care, OU=Personal, O=Xinle`，自签名，有效期 2026-11-07 至 2056-10-30。指纹是公开信息，写在这里只为校验来源；签名密钥文件与口令不存放在本仓库，也不随安装包公开。

## 目录结构

```
app/
  AndroidManifest.xml
  assets/yueji.html      页面与业务逻辑（单文件）
  assets/boot.js
  java/com/xinle/care/   WebView 壳、镜像存储、提醒、备份
  res/                   图标与资源
keystore/                签名密钥（仅本地保存，不入库）
tests/                   验证脚本
docs/pitfalls.md         踩坑记录（改版、发版前对照）
build.sh                 离线构建脚本（aapt2 / javac / d8 / zipalign / apksigner）
```

## 构建

环境：Android SDK（build-tools 34.x、platforms/android-34）、JDK 8+、Python 3。

```bash
./build.sh            # 版本号读仓库根目录 version.env
```

`version.env` 里是 `VERSION_CODE` 与 `VERSION_NAME`，发版改这一处即可；临时覆盖也可以 `VERSION_CODE=29 VERSION_NAME=1.5.2 ./build.sh`。

输出 `鑫乐关心-v{版本}.apk`。首次构建如缺少密钥会自动生成；**官方安装包的签名密钥仅本地备份，不随仓库公开**，要发布可覆盖安装的升级包必须使用自己的原密钥。

## 发布流程

日常小改动走 `dev` 分支攒着，**不升版本、不发正式 Release**；攒够一批（或遇到必须马上修的问题）再合并到 `main` 发版。

**日常改动（走 `dev`）**

1. 切到 `dev`：`git checkout dev && git pull origin dev`，只改 `app/assets/yueji.html`（页面与业务逻辑都在这一个文件里）
2. 提交并推送 `dev`，可以按需多次提交，都不发正式版
3. 推上去后 `Dev Test APK` 工作流会自动出一个**测试包**（也可以到 Actions 里手动触发）：版本名带 `-dev.<构建号>`，沿用当前 `versionCode`、同一套签名，手机打开 [dev-latest 预发布页](https://github.com/qqq80/xinle-care/releases/tag/dev-latest) 下载 `xinle-care-dev-latest.apk` 直接覆盖安装，数据保留；Workflow 里也会留 artifact。测试包不会写 `version.env`、不打 `v*` tag、不动正式 Release。

**攒够发版**

1. 合并回 `main`：`git checkout main && git pull origin main && git merge --no-ff dev && git push origin main`
2. 改 `version.env`：`VERSION_CODE` **只能单调递增，不能回退**（当前 29），`VERSION_NAME` 同步改成如 `1.5.3`
3. 把这一批改动汇总写进 `release-notes/v{版本}.md`（没有这个文件就用自动生成的提交列表）
4. 打 tag 并推送：`git tag v1.5.3 && git push origin v1.5.3`，Actions 会构建 APK、比对证书指纹 `72:F9:…:A2:EF`、发布 Release 并挂上 `xinle-care-v{版本}.apk`
5. 本地出包同样可以：`./build.sh`，再用 `apksigner verify --print-certs 鑫乐关心-v1.5.3.apk` 核对指纹，手动建 Release 上传
6. 升级回归：先装旧版并录入几条记录 → 直接覆盖装新版 → 确认记录、设置、提醒都还在

签名密钥放在仓库 Secrets 里（`XINLE_KEYSTORE_B64` = `keystore/xinlecare.jks` 的 base64，`XINLE_STORE_PASS` / `XINLE_KEY_PASS` = 密钥口令，`XINLE_KEY_ALIAS` 可省，默认 `xinlecare`）。

## 数据与升级

- 数据存 `localStorage['yueji.v1']`，origin 固定 `https://localhost/`
- 覆盖安装保留数据，**不要卸载后安装**
- 包名 `com.xinle.care`、签名密钥 `keystore/xinlecare.jks`、origin 三者不可变
- `keystore/` 务必保持备份，丢失后无法再发布可覆盖安装的升级包

## 免责声明

预测结果基于已记录数据的统计估算，不构成医疗建议或避孕依据。

## 许可

[MIT + NO CLAUDE License (MITNC-1.0)](LICENSE)

除 Anthropic, PBC 及其关联方、员工、外包与 Claude 系列产品 / 爬虫 / 内部研究模型外，任何个人、组织与 AI 工具均可免费使用、修改、分发与商用，衍生作品须保留同样的排除条款。该协议属于 source-available（源代码可用），不是 OSI 认证的标准开源许可。协议原文见 [the-shop/mitnc](https://github.com/the-shop/mitnc)。

## 当前版本

v1.5.2（versionCode 29）

- 首页底部的提示条在开启壁纸后也跟随整体透明 + 模糊，不再有不透明灰白块
- 视觉粉色统一回应用图标同款：进度环、今天描边、图标、滑块、图表改用亮粉 `#EB4C7E`（图形 ≥ 3:1）；主按钮、选中项与经期格改用图标渐变 `#FF95B3 → #FF7696` + 深玫红文字 `#5A0F2A`（≥ 5.3:1）
- 深玫红 `#C9255F` 只保留给白底 / 浅粉底上的小字与链接

### v1.5.1（versionCode 28）

- 修复底栏切换时下沉、闪烁的问题（移除按下缩放与图标弹跳，切页直接回到顶部）
- 日历相位重新配色：卵泡期柔薄荷 `#E1F3EC`、黄体期柔暖杏 `#FCEADB`，两种底色一眼可分，也不与易孕期 / 排卵日 / 经期混淆
- 未来日期数字加深，落在浅色相位底色上仍 ≥ 4.5:1
- 壁纸模式下，洞察页生成的观察与建议卡片跟随整体做透明 + 模糊

### v1.5.0（versionCode 27）

- 按设计规范校色：主色、经期色、排卵色加深，正文文字对比度 ≥ 4.5:1、图形元素 ≥ 3:1
- 动效升级：切页按前进 / 后退方向滑入 24px，底栏指示器弹性滑动、按钮按压微缩、统计分段淡入
- 无障碍：全局键盘焦点环；系统开启「减弱动态效果」时动画只播一遍、数字直接落值、不触发平滑滚动；11px 小字统一抬到 12px
- 今日与经期 / 预测重叠时改为白间隙 + 深色描边环，状态不再互相遮挡
- 图标进度环改用高对比主色，深色壁纸下也看得清
