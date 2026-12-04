# PowerShell scripts

Các entry point PowerShell dùng cho kiểm thử và demo được gom tại đây. Chạy từ thư mục gốc repository:

```powershell
# Chạy kiểm thử/build các module
powershell -ExecutionPolicy Bypass -File .\test\verify.ps1

# Bỏ bước Docker/Move khi chỉ kiểm tra các module
powershell -ExecutionPolicy Bypass -File .\test\verify.ps1 -SkipDockerChecks

# Build và khởi động môi trường demo
powershell -ExecutionPolicy Bypass -File .\test\demo.ps1

# Dùng build hiện có và chạy acceptance qua API/Sui
powershell -ExecutionPolicy Bypass -File .\test\demo.ps1 -SkipBuild -Verify
```

`verify.ps1` gọi các bộ kiểm thử/build trong backend, SDK, MCP, Signer và frontend; kiểm tra Docker/Move trừ khi dùng `-SkipDockerChecks`. PostgreSQL/Redis integration tests cần cấu hình dịch vụ test riêng như mô tả trong [hướng dẫn vận hành](../docs/Operation_Guide.md).

`demo.ps1` khởi động dịch vụ local; tùy chọn `-Verify` tạo dữ liệu mẫu và gửi giao dịch Sui thật trong môi trường đã cấu hình. Xem [hướng dẫn demo](../docs/Demo_Guide.md).

Cả hai script xác định repository root từ vị trí file, nên không phụ thuộc thư mục hiện tại khi được gọi bằng đường dẫn tuyệt đối. `.env`, `.m2`, `.demo`, các module và Docker bind mount tiếp tục nằm tại repository root. Các test theo module vẫn ở thư mục của từng module; các helper JavaScript/Python vẫn ở `scripts/`.
