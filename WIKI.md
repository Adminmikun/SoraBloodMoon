# SoraBloodMoon — WIKI Quản Trị & Vận Hành

## 1. Danh sách Lệnh

Lệnh gốc: `/sorabloodmoon` (rút gọn: `/bloodmoon`, `/bm`, `/trangmau`)

### Lệnh Người chơi (`sorabloodmoon.use`)
- `/bm` hoặc `/bm gui` — Mở GUI 27 slot thống nhất Java/Bedrock (trạng thái, thưởng `500đ` mỗi quái / `1,000đ` Mutant & Khổng Lồ, thông tin quái, Top 5 thợ săn).
- `/bm info` — Xem nhanh trạng thái Trăng Máu & tiến độ săn quái trong khung chat.

### Lệnh Quản trị (`sorabloodmoon.admin`)
- `/bm start [world] [giây]` — Kích hoạt Trăng Máu ngay lập tức (nhập `0` ở tham số giây để kéo dài đến bình minh).
- `/bm stop [world]` — Kết thúc Trăng Máu đang diễn ra.
- `/bm spawn <loại_quái>` — Triệu hồi quái đặc biệt tại vị trí đang đứng để test:
  - `ENHANCED`, `BREACHER`, `BUILDER`, `TNT_BOMBER`, `MACE_ELYTRA`, `BLOOD_WITCH`, `MUTANT_ZOMBIE`, `MUTANT_SKELETON`, `MUTANT_CREEPER`, `MUTANT_SPIDER`, `MUTANT_ENDERMAN`, `TITAN_ZOMBIE`, `TITAN_SKELETON`, `TITAN_CREEPER`, `TITAN_SPIDER`.
- `/bm farm scan` — Kiểm tra tại vị trí đang đứng: trạng thái Claim GriefPrevention, điểm chết, số quái bị kẹt, nhận diện Ocean/Sky Mega Farm và kết luận quái có được phá/đặt block hay không.
- `/bm farm list` — Liệt kê toàn bộ vùng Farm tự động, vùng Farm thủ công và vùng Bảo vệ tuyệt đối.
- `/bm farm add [bán_kính_ngang] [bán_kính_dọc]` — Đánh dấu thủ công một vùng Máy Farm vĩnh viễn.
- `/bm farm protect [bán_kính_ngang] [bán_kính_dọc]` — Đánh dấu một vùng Bảo vệ tuyệt đối (quái không bao giờ phá/bắc block).
- `/bm farm remove` — Xóa vùng Farm/Bảo vệ ngay tại vị trí đang đứng.
- `/bm farm clear` — Xóa toàn bộ các vùng Farm tự động đang lưu tạm.
- `/bm stats <player>` — Xem thống kê săn quái & tiền thưởng Trăng Máu của người chơi.
- `/bm reload` — Tải lại `config.yml` và `messages.yml`.

## 2. Phân quyền LuckPerms (Copy từng lệnh)

Cấp quyền dùng lệnh `/bm` cho người chơi mặc định:

```
lp group default permission set sorabloodmoon.use true
```

Cấp quyền quản trị cho nhóm Admin:

```
lp group admin permission set sorabloodmoon.admin true
```

## 3. Cơ chế nhận diện Máy Farm Quái & Bảo vệ Claim

1. **Ngoài vùng Máy Farm:** Quái không được phá hay đặt bất kỳ block nào, kể cả trong Claim GriefPrevention hay ngoài hoang dã. Nhà ở, kho đồ và công trình bình thường của người chơi được giữ nguyên 100%.
2. **Tự động phát hiện Máy Farm (Auto-Farm Zone):**
   - **Mật độ chết cao:** Nhiều quái thù địch chết dồn trong 1 cụm nhỏ trong vòng `180s` (rơi từ trên cao, hố chết, bẫy nước, lửa trại, magma hoặc kill chamber).
   - **Cụm quái bị kẹt (Anti-AFK):** `>= 3` quái Trăng Máu bị kẹt không đánh tới được người chơi đứng gần (hoặc chỉ cần `>= 2` con nếu ở **farm trên biển / trên cao** `Y >= 95` hoặc quanh khối Spawner/trapdoor/slab/hopper).
   - **Chống nhận nhầm nhà dân:** Nếu khu vực có nhiều giường, bàn chế tạo, lò nung, tủ sách mà không có Spawner hay cấu trúc farm biển/trên cao, plugin tự bỏ qua để bảo vệ nhà người chơi.
3. **Trong vùng Máy Farm (kể cả khi farm có Claim GriefPrevention):**
   - `BREACHER` đào xuyên tường/sàn/kính/trapdoor/slab bằng Cúp/Xẻng.
   - `BUILDER` bắc cầu & xếp cột leo lên bằng block **tồn tại vĩnh viễn** (`placed-blocks-persist: true`).
   - `TNT_BOMBER` mặc định **không phá block** (`break-blocks: false`), chuyên nổ chết người chơi **bỏ qua Totem of Undying**.
   - **Khối `SPAWNER` (và `TRIAL_SPAWNER`, `BEDROCK`, cổng End/Nether...) bị khóa cứng trong mã nguồn — không bao giờ bị phá.**
4. **Khu vực luôn miễn nhiễm:** Các thế giới trong `excluded-worlds` (mặc định `world_spawn`, `world_nether`, `world_the_end`), bán kính `spawn-safe-radius` quanh World Spawn và các vùng `/bm farm protect`.

## 4. PlaceholderAPI

| Placeholder | Mô tả |
| --- | --- |
| `%sorabloodmoon_active%` | `true` nếu Trăng Máu đang diễn ra, ngược lại `false` |
| `%sorabloodmoon_status%` | `Đang diễn ra` hoặc `Bình yên` |
| `%sorabloodmoon_time_left%` | Thời gian còn lại (`MM:SS` hoặc `--:--`) |
| `%sorabloodmoon_kills%` | Tổng số quái Trăng Máu người chơi đã tiêu diệt |
| `%sorabloodmoon_night_kills%` | Số quái đã tiêu diệt trong đêm Trăng Máu hiện tại |
| `%sorabloodmoon_progress%` | Tiến độ mốc thưởng hiện tại (vd `7/10`) |
| `%sorabloodmoon_money_earned%` | Tổng tiền thưởng đã nhận từ Trăng Máu |
| `%sorabloodmoon_mutants_killed%` | Tổng số quái Đột Biến (Mutant) đã hạ gục |
| `%sorabloodmoon_farm_zones%` | Số vùng Máy Farm đang bị quái kích hoạt phá |

## 5. Lưu trữ & Hiệu năng

- Dữ liệu người chơi và vùng thủ công lưu tại `plugins/SoraBloodMoon/data.db` bằng **SQLite WAL** chạy hoàn toàn trên luồng nền (không block main thread).
- Mọi tính toán giới hạn ngày & hiển thị thời gian sử dụng múi giờ **`UTC+7` (`Asia/Ho_Chi_Minh`)**.
- Bỏ qua các quái có `SpawnReason.CUSTOM` hoặc đã có tên riêng để không xung đột với `EliteMobs`.
