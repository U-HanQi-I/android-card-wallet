# 卡包 · Android

一个离线卡面收藏工具。点击「+」从相册选图，可填写卡名、发卡银行、卡号、有效期、CVV/CVC 和其他备注。首页会叠放卡片；点可见部分可看完整卡面与已填写的资料。

有两张或更多卡片时，点首页「排序」可置顶、上移或下移卡片。点「保存」应用顺序，取消或返回会放弃本次调整。新增卡片仍排在最前面。

卡号和 CVV 加密保存在本机，默认遮挡，离开页面或应用后会重新遮挡。详情页点「显示」后可复制不带空格的完整卡号。应用内不弹出身份验证。同一签名的测试版可以直接覆盖安装，已有卡片和资料会保留。

测试版支持 Android 8.0 及以上（API 26+）。数据保存在当前设备的应用私有目录，卸载或清除应用数据会移除收藏。App 无需联网、登录或广泛相册权限。

## 构建

使用 JDK 17 和 Android SDK Platform 35、Build Tools 35.0.0。可直接在 Android Studio 打开此目录，或设置 `ANDROID_HOME` 后运行：

```sh
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

APK 位于 `app/build/outputs/apk/debug/app-debug.apk`。这是用于安装体验的调试签名包。主要手工验收流程见 [QA.md](QA.md)。
