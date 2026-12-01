# 第三方组件声明

本项目的 APK 内含以下第三方二进制，均以独立可执行文件或动态库形式打包，
通过 `app/src/main/jniLibs/arm64-v8a/` 随安装释放。

---

## N_m3u8DL-RE

- **文件**：`libnm3u8dlre.so`（原 `N_m3u8DL-RE`，单体 AOT 编译为 arm64 ELF）
- **版本**：v0.6.0-beta (2026-06-28)
- **用途**：HLS / DASH 流解析与多线程下载、分片合并
- **许可**：MIT License
- **项目地址**：https://github.com/nilaoda/N_m3u8DL-RE

```
MIT License

Copyright (c) 2022 nilaoda

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

---

## FFmpeg

- **文件**：`libffmpeg.so`（FFmpeg 9.1 静态 CLI，改名）
- **版本**：9.1
- **用途**：分离音视频轨的重封装（remux），MP4 的 faststart 处理
- **许可**：LGPL v2.1 或 later（本项目构建时未启用任何 GPL 组件，`--disable-encoders`）
- **项目地址**：https://ffmpeg.org

FFmpeg 以**独立可执行程序**形式被调用（`ProcessBuilder` 启动子进程），
不与本项目代码静态链接，属于聚合分发。

如需 FFmpeg 源码或重新构建的配置，见本项目 README 的「技术架构」一节。
LGPL 全文：https://www.gnu.org/licenses/old-licenses/lgpl-2.1.html

---

## OpenSSL

- **文件**：`libcrypto.so`、`libssl.so`
- **版本**：1.1.1w
- **用途**：为 N_m3u8DL-RE 提供 HTTPS/TLS 支持（引擎硬编码依赖 `a2d_ASN1_OBJECT` 符号，故锁定 1.1.1 系列）
- **许可**：OpenSSL License + Original SSLeay License（双许可，含广告条款）
- **项目地址**：https://www.openssl.org

```
This product includes software developed by the OpenSSL Project
for use in the OpenSSL Toolkit (http://www.openssl.org/)

This product includes cryptographic software written by Eric Young
(eay@cryptsoft.com).
```

完整许可文本见 OpenSSL 源码包中的 `LICENSE` 文件。

---

## 说明

以上组件均为**原样分发**，本项目未对其源代码做功能性修改
（仅对二进制文件重命名并调整 SONAME 以适配 Android 的库加载机制）。

各组件的著作权归其原作者所有。若你是权利人且认为本项目的分发方式不妥，
请通过 Issue 联系，会尽快处理。
