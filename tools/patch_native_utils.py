#!/usr/bin/env python3
"""Tham chiếu các điểm vá ARM64 cho libnative_utils.so.

Module Xposed đã tự áp dụng các điểm này lúc Zalo tải thư viện (xem
NativeLibraryPatchHook.java). Script này dùng để kiểm tra/áp dụng thủ công
trước khi cài APK và là nguồn duy nhất để đối chiếu offset khi cần cập nhật.
"""
import os
import sys
import hashlib
import argparse

# Hằng số cấu hình
ORIGINAL_SHA256 = "dd8f1601ebd5c34c18a8c5993e703916e51cf17ae9fa87caf0445c37283bbbeb"

# Tổng hợp các điểm vá (patches) trong file .so
# Phải giữ đồng bộ với PATCH_SITES trong NativeLibraryPatchHook.java
PATCHES = {
    0x2bc98: {
        "name": "Signer Failure / Return Patch",
        "original": b"\xe0\x03\x1f\x2a",
        "patched": b"\x20\x00\x80\x52"
    },
    0x2812c: {
        "name": "Initialization Branch Patch (NOP)",
        "original": b"\x00\x01\x00\x36",
        "patched": b"\x1f\x20\x03\xd5"
    },
    0x2c4ec: {
        "name": "JNI Exit Call Patch (NOP)",
        "original": b"\x00\x01\x3f\xd6",
        "patched": b"\x1f\x20\x03\xd5"
    }
}


def patch_so_bytes(data: bytes) -> bytes:
    """Kiểm tra SHA-256, kiểm tra tính hợp lệ tại các offset và tiến hành patch bytes ARM64."""
    mutable_data = bytearray(data)

    # 1. Kiểm tra mã SHA-256
    sha256_hash = hashlib.sha256(data).hexdigest()
    if sha256_hash != ORIGINAL_SHA256:
        print(f"[!] Cảnh báo: Mã SHA-256 không khớp hoàn toàn ({sha256_hash}). Đang kiểm tra chi tiết các offset...")

    # 2. Kiểm tra giới hạn kích thước và bytes gốc tại từng offset
    print("[*] Đang kiểm tra tính hợp lệ của các offset trong native library...")
    for offset, info in PATCHES.items():
        orig = info["original"]
        if offset + len(orig) > len(mutable_data):
            raise ValueError(f"Lỗi: Offset 0x{offset:x} vượt quá kích thước của thư viện .so")

        actual = mutable_data[offset:offset + len(orig)]
        if actual != orig:
            raise ValueError(
                f"Lỗi: Không khớp câu lệnh tại {info['name']} (offset 0x{offset:x})! "
                f"Kỳ vọng {orig.hex()}, nhận được {actual.hex()}. "
                "Có thể phiên bản thư viện khác với phiên bản dự kiến (26.08.01)."
            )
    print("[+] Kiểm tra thành công tất cả các site mục tiêu!")

    # 3. Ghi đè mã đã patch tại các offset
    print("[*] Đang tiến hành patch thư viện .so...")
    for offset, info in PATCHES.items():
        patched = info["patched"]
        mutable_data[offset:offset + len(patched)] = patched
        print(f" [+] Đã áp dụng vá: {info['name']} tại 0x{offset:x}")

    return bytes(mutable_data)


def patch_so_file(input_path: str, output_path: str):
    """Đọc, patch và ghi lại file .so mới."""
    if not os.path.exists(input_path):
        print(f"[-] Không tìm thấy file: {input_path}")
        sys.exit(1)

    print(f"[*] Đang đọc file: {input_path}")
    try:
        with open(input_path, 'rb') as f:
            so_data = f.read()

        patched_data = patch_so_bytes(so_data)

        with open(output_path, 'wb') as f:
            f.write(patched_data)

        print(f"[+] Patch file .so thành công! File lưu tại: {output_path}")

    except Exception as e:
        print(f"[-] Đã xảy ra lỗi trong quá trình patch: {e}")
        sys.exit(1)


def main():
    parser = argparse.ArgumentParser(description="Python Patcher trực tiếp cho file libnative_utils.so")
    parser.add_argument("input_so", help="Đường dẫn tới file libnative_utils.so gốc")
    parser.add_argument("-o", "--output", help="Đường dẫn file .so sau khi patch (mặc định tự động thêm _patched.so)")

    args = parser.parse_args()

    input_file = args.input_so
    if args.output:
        output_file = args.output
    else:
        base, ext = os.path.splitext(input_file)
        output_file = f"{base}_patched{ext}"

    patch_so_file(input_file, output_file)


if __name__ == "__main__":
    main()
