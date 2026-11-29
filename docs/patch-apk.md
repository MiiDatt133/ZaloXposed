# Patch APK để đổi biểu tượng Zalo

Module ZaloXposed chạy **bên trong** tiến trình Zalo nên không thể tự thêm biểu tượng ra màn hình chính. Muốn đổi icon, APK Zalo phải được patch để khai báo sẵn các `activity-alias`; module chỉ bật/tắt các alias đó.

> Mục **Biểu tượng ứng dụng** trong phần cài đặt sẽ hiện *"Không khả dụng trên APK này"* cho đến khi APK được patch đúng như hướng dẫn bên dưới.

---

## 1. Module nhận diện icon như thế nào?

Module quét các `activity-alias` trong APK và chỉ lấy những alias thoả cả hai điều kiện:

- `android:targetActivity="com.zing.zalo.ui.ZaloLauncherActivity"`
- Tên alias có chứa chuỗi `.icon.`

Tên hiển thị là phần sau `.icon.`. Ví dụ:

| Tên alias | Hiển thị |
|---|---|
| `com.zing.zalo.zaloxposed.icon.Original` | Original |
| `com.zing.zalo.zaloxposed.icon.Dark` | Dark |
| `com.zing.zalo.zaloxposed.icon.Neon` | Neon |

Bạn có thể dùng tiền tố khác, miễn là tên alias có `.icon.`. Module không phụ thuộc vào tên cụ thể.

---

## 2. Chuẩn bị

- APK Zalo gốc (ví dụ `Zalo.apk`).
- [apktool](https://apktool.org/) để giải nén và build lại.
- `apksigner` (trong Android SDK build-tools) hoặc một công cụ patch có sẵn (NPatch, Morphe, ...).
- Các file ảnh icon bạn muốn dùng (PNG, tốt nhất 432×432 hoặc 512×512).

> Nếu dùng công cụ patch có sẵn, hãy bỏ qua phần apktool và chỉ cần thêm đúng các alias + quyền như mô tả.

---

## 3. Giải nén APK

```bash
apktool d Zalo.apk -o zalo
```

Các thư mục cần sửa:

```text
zalo/
├── AndroidManifest.xml
└── res/
    └── mipmap-xxxhdpi/
```

---

## 4. Thêm ảnh icon

1. Chép ảnh vào `zalo/res/mipmap-xxxhdpi/`.
2. Đặt tên không dấu, không khoảng trắng, ví dụ:

```text
res/mipmap-xxxhdpi/zx_icon_original.png
res/mipmap-xxxhdpi/zx_icon_dark.png
res/mipmap-xxxhdpi/zx_icon_neon.png
```

Tên file sẽ được dùng trong `android:icon` và `android:roundIcon`.

### Tuỳ chọn: adaptive icon (Android 8+)

Nếu muốn icon hiển thị đẹp hơn, tạo thêm file XML:

`res/mipmap-anydpi-v26/zx_icon_dark.xml`

```xml
<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@color/zx_icon_dark_background" />
    <foreground android:drawable="@mipmap/zx_icon_dark_foreground" />
    <monochrome android:drawable="@mipmap/zx_icon_dark_monochrome" />
</adaptive-icon>
```

Và thêm màu nền vào `res/values/colors.xml`:

```xml
<color name="zx_icon_dark_background">#101418</color>
```

Sau đó dùng `android:icon="@mipmap/zx_icon_dark"` như bình thường.

---

## 5. Sửa `AndroidManifest.xml`

### 5.1. Bỏ category LAUNCHER khỏi alias gốc

Tìm component có tên `com.zing.zalo.ui.SplashActivity` (có thể viết là `.ui.SplashActivity`) và xoá dòng category LAUNCHER:

```xml
<activity-alias
    android:name="com.zing.zalo.ui.SplashActivity"
    android:targetActivity="com.zing.zalo.ui.ZaloLauncherActivity"
    ...>

    <intent-filter>
        <action android:name="android.intent.action.MAIN" />
        <!-- Xoá dòng dưới đây -->
        <category android:name="android.intent.category.LAUNCHER" />
    </intent-filter>

</activity-alias>
```

> Giữ lại action `MAIN` và các meta-data (shortcuts) để Zalo vẫn hoạt động bình thường.

### 5.2. Thêm các alias icon

Thêm ngay sau alias gốc, bên trong thẻ `<application>`:

```xml
<!-- Icon gốc: bật sẵn -->
<activity-alias
    android:name="com.zing.zalo.zaloxposed.icon.Original"
    android:targetActivity="com.zing.zalo.ui.ZaloLauncherActivity"
    android:enabled="true"
    android:exported="true"
    android:icon="@mipmap/zx_icon_original"
    android:roundIcon="@mipmap/zx_icon_original">

    <intent-filter>
        <action android:name="android.intent.action.MAIN" />
        <category android:name="android.intent.category.LAUNCHER" />
    </intent-filter>

</activity-alias>

<!-- Icon tuỳ chọn: tắt sẵn -->
<activity-alias
    android:name="com.zing.zalo.zaloxposed.icon.Dark"
    android:targetActivity="com.zing.zalo.ui.ZaloLauncherActivity"
    android:enabled="false"
    android:exported="true"
    android:icon="@mipmap/zx_icon_dark"
    android:roundIcon="@mipmap/zx_icon_dark">

    <intent-filter>
        <action android:name="android.intent.action.MAIN" />
        <category android:name="android.intent.category.LAUNCHER" />
    </intent-filter>

</activity-alias>
```

Quy tắc:

- **Đúng một alias** có `android:enabled="true"` tại thời điểm cài.
- Các alias còn lại `android:enabled="false"`.
- Luôn giữ alias `Original` để người dùng quay về icon gốc.

---

## 6. Quyền cho hình nền từ thư mục

Nguồn **Folder** đọc ảnh từ:

```text
/sdcard/ZaloXposed/bg
```

Để dùng được, APK phải khai báo quyền trong `AndroidManifest.xml`:

```xml
<uses-permission android:name="android.permission.READ_EXTERNAL_STORAGE" />
<uses-permission android:name="android.permission.WRITE_EXTERNAL_STORAGE" />
<uses-permission android:name="android.permission.MANAGE_EXTERNAL_STORAGE" />
```

- Android 10 trở xuống: cần `READ/WRITE_EXTERNAL_STORAGE`.
- Android 11 trở lên: cần `MANAGE_EXTERNAL_STORAGE` (quyền "Truy cập tất cả tệp").

Nếu APK **không khai báo** các quyền trên, module sẽ chặn chọn nguồn **Folder** và hiện thông báo thay vì để ảnh nền bị lỗi.

Sau khi cài, vào **Cài đặt hệ thống → Ứng dụng → Zalo → Quyền → Tệp và phương tiện** (hoặc "Truy cập tất cả tệp") để cấp quyền.

---

## 7. Build và ký lại

```bash
apktool b zalo -o Zalo-patched.apk
```

Ký lại bằng key của bạn:

```bash
apksigner sign --ks my-release-key.jks --out Zalo-signed.apk Zalo-patched.apk
```

Nếu APK dùng key khác key đã cài, bạn phải gỡ Zalo cũ trước khi cài (sẽ mất dữ liệu cục bộ). Nếu dùng công cụ patch như NPatch/Morphe, công cụ sẽ tự xử lý phần ký.

---

## 8. Kiểm tra

1. Cài APK đã patch.
2. Mở Zalo → **Cá nhân** → **ZaloXposed** → **Giao diện** → **Biểu tượng ứng dụng**.
3. Danh sách sẽ hiện các alias bạn đã thêm (Original, Dark, Neon, ...).
4. Chọn icon → màn hình chính cập nhật sau vài giây.

Nếu mục này vẫn hiện *"Không khả dụng trên APK này"*:

- Kiểm tra alias có đúng `targetActivity` là `com.zing.zalo.ui.ZaloLauncherActivity`.
- Kiểm tra tên alias có chứa `.icon.`.
- Kiểm tra alias có `MAIN` + `LAUNCHER` intent-filter.
- Khởi động lại Zalo sau khi cài APK mới.

---

## 9. Giới hạn

- Module chỉ đổi **icon ngoài màn hình chính**. Icon thông báo và splash vẫn do APK quyết định.
- Nếu APK bị cập nhật, các alias có thể mất; hãy patch lại.
- Không đặt hai alias cùng bật; launcher có thể hiện hai icon.
- Tên alias và tên file ảnh nên cố định giữa các lần patch để cài đè không lỗi.

---

## 10. Vá native library trong lúc chạy

Module có một hook **luôn bật**, không cần bật trong cài đặt: `NativeLibraryPatchHook`. Trước khi Zalo gọi `System.loadLibrary("native_utils")`, hook nhận diện phiên bản thư viện rồi áp dụng 3 điểm vá ARM64 trong `libnative_utils.so`.

| Bản | Lệnh nhận diện (chỉ kiểm tra) | Nhánh khởi tạo | Lời gọi thoát JNI |
|---|---|---|---|
| 26.08.01 | `0x28160`: `bl …` (`a9 10 00 94`) | `0x2812c` → `nop` | `0x2c4ec` → `nop` |
| 26.11.01 | `0x26998`: `bl …` (`72 10 00 94`) | `0x26964` → `nop` | `0x2ac48` → `nop` |

Điểm trả về thất bại của kiểm tra ký (`mov w0, wzr` → `mov w0, #1`) **không dùng offset cứng**: hook quét toàn bộ file để tìm đúng cấu trúc `bl` → nhánh điều kiện → `mov w0, wzr` → `b …`. Cách này dùng được cho cả hai bản.

Quy trình của hook:

1. Đọc `libnative_utils.so` từ `nativeLibraryDir` của Zalo, kiểm tra đây là ELF64 ARM64.
2. So sánh SHA-256 (`dd8f1601…83bbbeb`) chỉ để ghi log; sai hash vẫn tiếp tục nhận diện bằng lệnh.
3. Khớp lệnh nhận diện của bản nào thì kiểm tra tiếp nhánh khởi tạo và lời gọi thoát của bản đó; nếu thiếu lệnh thì bỏ qua.
4. Ghi bytes đã vá. Ưu tiên ghi đè ngay file trong `nativeLibraryDir` nếu có quyền; nếu không, chép bản vá vào `filesDir/zx-native/` và chuyển hướng lời gọi `loadLibrary` tới bản đó.
5. Nếu sai phiên bản, sai lệnh, hoặc không ghi được: hook **bỏ qua** và để Zalo nạp thư viện gốc (fail-open).

Script [`tools/patch_native_utils.py`](../tools/patch_native_utils.py) ghi rõ 3 offset của bản 26.08.01 để patch thủ công. Nếu đổi offset bản đó, phải sửa cả script và `NativeLibraryPatchHook` cho đồng bộ; bản 26.11.01 chỉ nằm trong hook.

> Lưu ý: đây là nỗ lực "best effort". Trên một số bản Android/APK, thư mục `lib/arm64/` không cho ghi và việc nạp bản sao từ `filesDir` có thể không phân giải được dependency. Nếu gặp lỗi, hãy patch file `.so` trực tiếp trong APK trước khi cài — cách đó luôn ổn định. Patch APK kiểu đó cũng nên xoá các thư viện ngoài `arm64-v8a` để Zalo không nạp nhầm ABI cũ.

