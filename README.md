# 鑫乐关心 · 月记

个人经期记录 Android 应用。纯原生 WebView 壳 + 单文件 HTML，无 Gradle、无第三方依赖，离线可用。

## 功能

- 日历记录经期、痛经程度（5 档）、流量（4 档）
- 周期预测、统计与趋势图
- AI 摘要分析（OpenAI 兼容接口，适配 DeepSeek）
- 本地存储 + 镜像双写 + 备份恢复
- 桌面提醒与备份导出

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
build.sh                 离线构建脚本（aapt2 / javac / d8 / zipalign / apksigner）
```

## 构建

环境：Android SDK（build-tools 34.0.0、platforms/android-34）、JDK 8+、Python 3。

```bash
VERSION_CODE=20 VERSION_NAME=1.2.7 ./build.sh
```

输出 `鑫乐关心-v{版本}.apk`。首次构建如缺少密钥会自动生成；**官方安装包的签名密钥仅本地备份，不随仓库公开**，要发布可覆盖安装的升级包必须使用自己的原密钥。

## 数据与升级

- 数据存 `localStorage['yueji.v1']`，origin 固定 `https://localhost/`
- 覆盖安装保留数据，**不要卸载后安装**
- 包名 `com.xinle.care`、签名密钥 `keystore/xinlecare.jks`、origin 三者不可变
- `keystore/` 务必保持备份，丢失后无法再发布可覆盖安装的升级包

## 当前版本

v1.2.7（versionCode 20）
