# SoraBloodMoon

Plugin sự kiện **Trăng Máu (Blood Moon)** thiết kế riêng cho **SoraMC (Paper / Leaf 26.2, Java 25, Cross-Play Java + Bedrock/Geyser)**.

## Tính năng chính

- **Sự kiện Trăng Máu tự động & thủ công:**
  - Tự kích hoạt theo chu kỳ/tỉ lệ đêm Minecraft (tránh `world_spawn`) hoặc Admin bật/tắt bằng lệnh `/bm start` / `/bm stop`.
  - BossBar đếm ngược, Title/Sound mở màn, hạt đỏ nhẹ tối ưu Bedrock, chặn ngủ giường khi Trăng Máu diễn ra, tổng kết Top Thợ Săn lúc bình minh.
- **Buff sức mạnh & 90% trang bị Sắt trở lên:**
  - Quái Trăng Máu trâu máu hơn, chạy nhanh hơn, đánh đau hơn và tầm phát hiện xa hơn.
  - **90% quái** mang giáp & vũ khí/công cụ từ **Sắt → Kim Cương → Netherite** (có tỉ lệ phù phép nhẹ), khóa drop vanilla = `0` để plugin tự kiểm soát **tỉ lệ rơi thấp** chống lạm phát.
- **5 dòng Quái Đột Biến (Mutant):**
  - Phóng to thực thể bằng `Attribute.SCALE` (hiển thị tốt cả Java & Bedrock):
    - `MUTANT_ZOMBIE`: Dậm đất hất tung + làm chậm + lao tới.
    - `MUTANT_SKELETON`: Bắn 3 mũi tên độc & yếu liên hoàn.
    - `MUTANT_CREEPER`: Nhảy vồ + vụ nổ sốc tuân thủ luật bảo vệ Claim.
    - `MUTANT_SPIDER`: Vồ tốc độ cao + Độc II & Chậm II.
    - `MUTANT_ENDERMAN`: Dịch chuyển sau lưng + Bóng tối.
- **Quái Công Cụ kiểu Zombie Apocalypse & Cảm Tử TNT xuyên Totem:**
  - `BREACHER` (Cầm Cúp & Xẻng): Hiện vết nứt block trực tiếp và đập xuyên tường/sàn/trapdoor/slab của máy farm quái.
  - `BUILDER` (Cầm công cụ + block): Tự xếp cột (pillar) và bắc cầu (bridge) leo lên chỗ đứng của player — **block đặt lên tồn tại vĩnh viễn không tự biến mất**.
  - `TNT_BOMBER` (Cảm Tử TNT): Lao vào kích nổ sau 1.75 giây cảnh báo — **vụ nổ bỏ qua Totem of Undying của player**!
- **Nhận diện Máy Farm Quái thông minh & Bảo vệ Claim tuyệt đối:**
  - Tự động phát hiện máy farm quái (hố rơi, phòng tối, kill chamber, farm trên biển/trên cao, mega farm) qua mật độ quái chết + cụm quái bị kẹt không đánh tới player + cấu trúc farm.
  - **Ngoài vùng máy farm:** Quái **KHÔNG BAO GIỜ** phá hay đặt block — nhà cửa, kho đồ và Claim GriefPrevention bình thường luôn an toàn 100%.
  - **Trong vùng máy farm (kể cả nằm trong Claim GriefPrevention):** Quái được phá & bắc block bình thường.
  - **Khối `SPAWNER` của player luôn được khóa cứng bảo vệ tuyệt đối.**
- **Phần thưởng chống AFK & chống lạm phát:**
  - Tăng EXP (`x2` đến `x5` tùy loại quái).
  - Rơi trang bị quái mặc (độ bền hao mòn) & vật phẩm hiếm với tỉ lệ thấp khi do player tự giết.
  - **Giết mỗi 10 quái Trăng Máu nhận ngay `$2,000`** qua Vault (lưu SQLite WAL bất đồng bộ, hỗ trợ giới hạn ngày `UTC+7`).
- **GUI 27 slot thống nhất Java + Bedrock:** Không dùng kính màu lấp ô trống, không phân biệt Chuột Trái/Phải.

## Yêu cầu hệ thống

- **Server:** Paper hoặc Leaf **26.2+**
- **Java:** **Java 25+**
- **Tích hợp (tùy chọn / softdepend):** `Vault`, `GriefPrevention`, `PlaceholderAPI`

## Hướng dẫn Build bằng Maven (Termux / Linux)

```bash
git clone <repo-url>
cd SoraBloodMoon
mvn clean package
```

File xuất ra sau khi bạn tự build nằm tại `target/SoraBloodMoon-1.0.0.jar`. Copy vào thư mục `plugins/` của backend `chill` rồi khởi động lại server.

## Tài liệu chi tiết

Xem [WIKI.md](./WIKI.md) để biết danh sách lệnh, quyền LuckPerms, PlaceholderAPI và hướng dẫn tinh chỉnh `config.yml`.
