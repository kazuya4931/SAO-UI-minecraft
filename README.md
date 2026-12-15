A **Sword Art Online–inspired** HUD, cascading menu, 3D multiplayer menu hologram, and optional RPG system mod for Minecraft.

> **Pure UI or Full RPG — Your Choice!**
> Works **client-only** on vanilla servers for the HUD, mob bars, shatter effect, and local menu. Install on **both client and server** to unlock synced parties, levels, PK cursors, 3D world menu holograms, and Boss Last Attack Bonuses. Want visuals only? Enable **Pure UI Mode** in one click!

---

## Features

### HUD & Visual Effects
- **SAO Player HUD**: Slanted color-coded HP bar, level display, food/armor indicators, and a dedicated **SAO Mount Health Bar**.
- **Mob Cursors & Floating HP Bars**: Floating directional cursors and dynamic health bars above entities.
- **Multi-Segment Boss Bars & 3D Celebration**: Layered boss HP bars with a 3D victory celebration upon defeating major bosses.
- **Polygon Shatter Death Effect**: Classic crystal polygon shatter animation when mobs or players are defeated, with a configurable shard cap (`200–3000`) for smooth performance.
- **SAO Cascading Menu (`ESC`)**: Circular icon menu featuring Player Status (LV, HP, DEF, ATK, equipped gear stats), Items, Quests (Advancements), Party management, in-game SAO UI Config, and quick access to the vanilla menu (`System`).
- **3D World Menu Hologram**: In multiplayer, other players can see a live 3D curved holographic menu floating in front of you as you navigate your UI — with an option to display text in each viewer's own language.

### RPG & Multiplayer Systems *(Server / Host)*
- **Independent SAO Level System**: Earn SAO EXP and gain bonus stats as you level up, with optional **Death Level Penalty**.
- **Mob & Loot Level Scaling**: Dynamic mob level scaling and level-based loot bonuses.
- **Party System (Unlimited Players)**: Create parties with no member limit, send/accept invites, kick members, transfer leadership, and toggle **Party Friendly-Fire Shield** and **Party XP Sharing** via `ESC → Party` or `/party` commands.
- **PK Cursor System**: Attacking or killing other players turns your cursor **Orange** or **Red** for 5 in-game days before clearing back to **Green**.
- **SAO Sword Skill Weapon Flash**: Hold the customizable **Sword Skill Charge** keybind (default: Right-Click; rebindable in `Options → Controls → Key Binds → SAO UI` to avoid shield conflicts) for `0.5s` while empty-handed or holding a melee weapon (sword, axe, pickaxe, shovel, hoe, etc.; ranged weapons excluded) to ignite a random single-color luminous flash on your weapon and boost your next melee strike by `1.25x` (stacks with vanilla critical hits). Consumed immediately upon left-click attack or releasing the key.
- **Boss Last Attack Bonus**: Announces the player who lands the finishing blow on a boss with a banner and bonus SAO EXP.

---

## Configuration & Settings

Open the in-game settings screen anytime via **`ESC` → `Settings` → `SAO UI Config`** (or edit `config/sao-ui.json`).

### Gameplay & Systems *(Server-controlled in multiplayer)*
| Setting | Description |
| --- | --- |
| **Pure UI Mode** | One-click preset that disables SAO level, mob scaling, loot scaling, and death penalty while keeping all HUD & menu visuals. |
| **SAO Level System** | Enable or disable the independent SAO leveling and stat bonus system. |
| **Death Level Penalty** | Toggle SAO level penalty on death. |
| **Mob Level Scaling** | Toggle dynamic mob level scaling. |
| **Level Loot Scaling** | Toggle level-based loot drop scaling. |
| **Party Friendly-Fire Shield** | Prevent party members from damaging each other *(party leader controllable)*. |
| **Party XP Sharing** | Share SAO EXP with nearby party members *(range configurable in `config/sao-ui.json`: 8–256 blocks, default 48; party leader controllable)*. |
| **PK Orange/Red Cursor** | Toggle Orange/Red PK cursor status for PvP actions. |
| **Boss Last Attack Bonus** | Toggle finishing-blow banner and bonus EXP rewards on bosses. |
| **Sword Skill Charge Flash** | Toggle holding the customizable Sword Skill Charge key (default: right-click, `0.5s`) with melee weapons or bare hand for a random single-color flash and `1.25x` melee damage boost. |

### HUD & Visual Effects *(Client-side)*
| Setting | Description |
| --- | --- |
| **HUD Scale** | Adjust overall SAO HUD size (`0.7x` – `1.3x`, default `1.0x`). |
| **Mob HP Bars & Cursors** | Show or hide floating mob cursors and health bars. |
| **SAO Mount Health Bar** | Show or hide the SAO-style mount HP bar while riding. |
| **Polygon Shatter Effect** | Toggle the polygon shatter death animation. |
| **Max Shatter Shards** | Set the maximum shard count (`200` – `3000`, default `1200`) to balance visuals and FPS. |
| **Boss 3D Celebration** | Toggle the 3D celebration visual when defeating a boss. |
| **3D World Menu Hologram** | Show other players' open SAO menus as 3D holograms in the world. |
| **Show 3D Menu Text** | Toggle text rendering on 3D world menu holograms. |
| **3D Menu Language** | Choose whether 3D hologram menu text uses **My Lang** (viewer's language) or **Original** (menu owner's language). |

---

## Commands

### Party Commands
- `/party create` — Create a new party
- `/party invite <player>` — Invite a player (no member limit)
- `/party accept` / `/party decline` — Respond to a pending invite
- `/party kick <player>` — Kick a member *(leader only)*
- `/party leader <player>` — Transfer leadership *(leader only)*
- `/party friendlyfire on|off` — Toggle party friendly-fire protection *(leader only)*
- `/party xpshare on|off` — Toggle party XP sharing *(leader only)*
- `/party leave` / `/party dissolve` — Leave or dissolve the party

### Admin Commands *(OP Level 2)*
- `/sao level get|set|add <player> [value]` — Inspect or modify a player's SAO level
- `/sao cursor set <player> green|orange|red` — Set a player's cursor color
- `/sao cursor clear <player>` — Reset a player's cursor back to Green

---

## Requirements & Languages
- **Mod Loaders & Versions**: Multi-loader support — please check the **Versions / Files** tab to download the build matching your Minecraft version and mod loader (e.g., Fabric, Forge, and future NeoForge releases).
- **Dependencies**:
  - **Fabric**: Requires [Fabric API](https://modrinth.com/mod/fabric-api).
  - **Forge / NeoForge**: Standalone — no extra required dependencies.
- **Languages Included**: English (`en_us`), Traditional Chinese (`zh_tw`), Japanese (`ja_jp`)

---

<details>
<summary>繁體中文介紹（點此展開）</summary>

### 模組簡介
**SAO UI** 這是一款受《刀劍神域》啟發的原創 Minecraft 介面與 RPG 系統模組。支援單純作為客戶端 UI 使用（可連原版伺服器），若同時安裝於伺服器與客戶端，可使用完整的組隊、等級、PK 游標、3D 世界全息選單與 Boss 尾刀獎勵系統。

### 主要功能
- **SAO 風格介面與特效**：斜切玩家血條、坐騎血條、怪物懸浮游標與血條、多段式 Boss 血條、多邊形碎裂死亡特效、Boss 擊殺 3D 慶祝特效。
- **環形階層主選單（按 `ESC` 開啟）**：可檢視角色屬性與裝備數值、成就、組隊管理、模組內建設定，並可透過「系統（System）」隨時切回原版選單。
- **3D 世界全息選單**：多人遊玩時，其他玩家在世界裡可以直接看到你打開的立體浮空選單，並支援自動以觀看者語系顯示文字。
- **可選 RPG 與多人系統（需伺服器端同步安裝）**：獨立 SAO 等級系統、死亡懲罰、怪物等級與掉寶縮放、無人數上限組隊（含友傷保護與經驗共享）、橘／紅名 PK 游標、Boss 尾刀獎勵（Last Attack Bonus）。
- **劍技蓄力武器閃光**：空手或手持近戰武器（劍、斧頭、鎬、鏟、鋤等；不含弓、弩等遠程武器）長按「**劍技蓄力**」按鍵（預設滑鼠右鍵，可於原版按鍵設定自由改鍵以避免與副手舉盾衝突）`0.5` 秒，武器將發出隨機單色光芒，下一次近戰攻擊傷害乘以 `1.25` 倍（可與原版爆擊疊加）；按左鍵揮擊或放開按鍵即重置（不論有無擊中），並可於設定頁面開關。
- **純 UI 模式（Pure UI Mode）**：一鍵關閉所有 RPG 數值與遊戲性改動，只保留介面與視覺特效。

### 設定方式
進入遊戲後按 **`ESC` → `設定（Settings）` → `SAO UI 設定（SAO UI Config）`** 即可即時調整所有玩法與視覺參數（設定檔位於 `config/sao-ui.json`）。

- **必要前置**：
  - **Fabric 端**：需安裝 **Fabric API**
  - **Forge／NeoForge 端**：免額外前置模組
- **內建語系**：繁體中文、英文、日文

</details>