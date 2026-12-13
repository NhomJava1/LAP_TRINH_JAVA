# PowerShell scripts

Các entry point PowerShell dùng cho kiểm thử được gom tại đây. Chạy từ thư mục gốc repository:

```powershell
# Chạy kiểm thử/build các module
powershell -ExecutionPolicy Bypass -File .\test\verify.ps1

# Bỏ bước Docker/Move khi chỉ kiểm tra các module
powershell -ExecutionPolicy Bypass -File .\test\verify.ps1 -SkipDockerChecks
```

`verify.ps1` gọi các bộ kiểm thử/build trong backend, SDK, MCP, Signer và frontend; kiểm tra Docker/Move trừ khi dùng `-SkipDockerChecks`. PostgreSQL/Redis integration tests cần cấu hình dịch vụ test riêng như mô tả trong [hướng dẫn vận hành](../docs/Operation_Guide.md).

Script xác định repository root từ vị trí file, nên không phụ thuộc thư mục hiện tại khi được gọi bằng đường dẫn tuyệt đối. Các test theo module vẫn ở thư mục của từng module; script kiểm tra bảo mật ở `scripts/`.
