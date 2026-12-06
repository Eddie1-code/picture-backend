#!/usr/bin/env python3
"""本地开发用种子数据生成器（仅开发环境，勿用于生产）。

做两件事：
1. 把 picture-backend/photots/ 下的原图转成两档尺寸，输出到
   picture-frontend/public/mock/ ，由 Vite 以同源静态资源提供。
   这是对线上「COS + 数据万象」压缩链路的本地模拟：
       线上  url = https://<bucket>.cos.../xxx.jpg
             thumbnailUrl = <url>?imageMogr2/thumbnail/400x
       本地  url = /mock/full/xx.jpg
             thumbnailUrl = /mock/thumb/xx.jpg
2. 根据生成结果（真实宽高 / 体积 / 主色调）产出
   picture-backend/sql/seed_dev_data.sql

依赖：Pillow。建议装在临时 venv 里，不要污染全局环境：
    python -m venv %TEMP%\\seedgen_venv
    %TEMP%\\seedgen_venv\\Scripts\\python -m pip install Pillow
    %TEMP%\\seedgen_venv\\Scripts\\python generate_seed.py

注意：图片标题/简介是为 UI 评估而生成的合成文案，会参考图片的
明暗与画幅来挑选措辞，但不保证与画面内容严格对应。
"""

from __future__ import annotations

import colorsys
import shutil
from dataclasses import dataclass, field
from pathlib import Path

from PIL import Image

# ---------- 路径 ----------
ROOT = Path(__file__).resolve().parents[3]          # d:\Code\Projects\picture
SRC_PHOTOS = ROOT / "picture-backend" / "photots"
OUT_MOCK = ROOT / "picture-frontend" / "public" / "mock"
OUT_SQL = ROOT / "picture-backend" / "sql" / "seed_dev_data.sql"

FULL_W = 1600
THUMB_W = 400
AVATAR_PX = 256
FULL_Q = 82
THUMB_Q = 78

# ---------- 固定 ID（便于外键引用与重复执行） ----------
UID_ADMIN, UID_A, UID_B = 10001, 10002, 10003
SPACE_PRIVATE, SPACE_TEAM = 20001, 20002
PIC_ID_BASE = 30000
POST_ID_BASE = 40000

# 密码统一为 12345678，哈希由 BcryptHashGenerator 生成
PWD_HASH = "$2a$10$RuL/s1VuTo7GBo1e3.faGO.tBzxSbz1MLJWAnrQgLUoSKBDopBWs2"

CATEGORIES = ["风景", "人文", "建筑", "动物", "静物", "植物", "抽象", "城市"]

TAG_POOL = {
    "风景": ["自然", "旷野", "光影"],
    "人文": ["日常", "纪实", "胶片"],
    "建筑": ["几何", "极简", "线条"],
    "动物": ["动物", "微距", "治愈"],
    "静物": ["静物", "质感", "桌面"],
    "植物": ["植物", "绿意", "微距"],
    "抽象": ["抽象", "色块", "实验"],
    "城市": ["城市", "街拍", "夜色"],
}

# 按「画幅 + 明暗」挑选措辞，避免文案与画面气质明显冲突
TITLES = {
    ("wide", "dark"): ["夜色横断", "低照度的地平线", "暗部里的长镜"],
    ("wide", "light"): ["开阔的午后", "一整片留白", "远处的亮面"],
    ("tall", "dark"): ["竖幅暗调", "垂直的阴影", "向上收束的暗"],
    ("tall", "light"): ["晴日竖幅", "明亮的纵深", "向上的光"],
    ("square", "dark"): ["方幅低语", "沉下来的色", "安静的暗面"],
    ("square", "light"): ["方幅微光", "轻的一帧", "均匀的明"],
}

INTROS = [
    "随手记录的一帧，保留了当时的光。",
    "没有做太多后期，尽量留住原本的色彩关系。",
    "在等一个合适的瞬间，快门比预想的晚了一点。",
    "构图上做了减法，把干扰的部分都让出去了。",
    "喜欢这种不太完美的曝光，有呼吸感。",
    "光线变化很快，这是唯一一张对上的。",
    None,  # 故意留空，用于验证空值降级
]


@dataclass
class Photo:
    idx: int
    slug: str
    src: Path
    width: int = 0
    height: int = 0
    size: int = 0
    color: str = ""
    shape: str = ""
    tone: str = ""
    crop: str | None = None          # 极端比例：'pano' / 'strip'
    tags: list[str] = field(default_factory=list)


def sql_str(v) -> str:
    """转义为 SQL 字面量，None -> NULL。"""
    if v is None:
        return "NULL"
    return "'" + str(v).replace("\\", "\\\\").replace("'", "''") + "'"


def dominant_color(im: Image.Image) -> str:
    """缩到 1x1 即为平均色，够用且快。"""
    r, g, b = im.convert("RGB").resize((1, 1), Image.LANCZOS).getpixel((0, 0))
    return f"0x{r:02x}{g:02x}{b:02x}"


def tone_of(hex_color: str) -> str:
    r = int(hex_color[2:4], 16) / 255
    g = int(hex_color[4:6], 16) / 255
    b = int(hex_color[6:8], 16) / 255
    lightness = colorsys.rgb_to_hls(r, g, b)[1]
    return "dark" if lightness < 0.45 else "light"


def shape_of(w: int, h: int) -> str:
    ratio = w / h
    if ratio > 1.25:
        return "wide"
    if ratio < 0.8:
        return "tall"
    return "square"


def resize_to_width(im: Image.Image, target_w: int) -> Image.Image:
    if im.width <= target_w:
        return im.copy()
    target_h = max(1, round(im.height * target_w / im.width))
    return im.resize((target_w, target_h), Image.LANCZOS)


def build_images() -> list[Photo]:
    if OUT_MOCK.exists():
        shutil.rmtree(OUT_MOCK)
    for sub in ("full", "thumb", "avatar"):
        (OUT_MOCK / sub).mkdir(parents=True, exist_ok=True)

    srcs = sorted(
        p for p in SRC_PHOTOS.iterdir()
        if p.suffix.lower() in {".jpg", ".jpeg"} and p.is_file()
    )
    if not srcs:
        raise SystemExit(f"没有找到源图：{SRC_PHOTOS}")

    photos: list[Photo] = []
    # 指定两张做极端比例裁切，用于验证布局稳定性
    extreme = {2: "pano", 5: "strip"}

    for i, src in enumerate(srcs):
        slug = f"{i + 1:02d}"
        photo = Photo(idx=i, slug=slug, src=src, crop=extreme.get(i))
        with Image.open(src) as im:
            im = im.convert("RGB")
            if photo.crop == "pano":       # 超宽 5:1
                target_h = max(1, im.width // 5)
                top = max(0, (im.height - target_h) // 2)
                im = im.crop((0, top, im.width, min(im.height, top + target_h)))
            elif photo.crop == "strip":    # 超高 1:5
                target_w = max(1, im.height // 5)
                left = max(0, (im.width - target_w) // 2)
                im = im.crop((left, 0, min(im.width, left + target_w), im.height))

            full = resize_to_width(im, FULL_W)
            full_path = OUT_MOCK / "full" / f"{slug}.jpg"
            full.save(full_path, "JPEG", quality=FULL_Q, optimize=True, progressive=True)

            thumb = resize_to_width(im, THUMB_W)
            thumb.save(OUT_MOCK / "thumb" / f"{slug}.jpg", "JPEG", quality=THUMB_Q, optimize=True)

            photo.width = full.width
            photo.height = full.height
            photo.size = full_path.stat().st_size
            photo.color = dominant_color(full)
            photo.tone = tone_of(photo.color)
            photo.shape = shape_of(photo.width, photo.height)

            category = CATEGORIES[i % len(CATEGORIES)]
            photo.tags = TAG_POOL[category][: 2 + (i % 2)]
        photos.append(photo)

    # 三个头像：取前三张中心方形裁切
    for n, photo in enumerate(photos[:3], start=1):
        with Image.open(photo.src) as im:
            im = im.convert("RGB")
            side = min(im.width, im.height)
            left = (im.width - side) // 2
            top = (im.height - side) // 2
            im.crop((left, top, left + side, top + side)) \
              .resize((AVATAR_PX, AVATAR_PX), Image.LANCZOS) \
              .save(OUT_MOCK / "avatar" / f"a{n}.jpg", "JPEG", quality=85, optimize=True)

    return photos


def title_for(photo: Photo) -> str:
    pool = TITLES[(photo.shape, photo.tone)]
    return pool[photo.idx % len(pool)]


def build_sql(photos: list[Photo]) -> str:
    L: list[str] = []
    add = L.append

    add("-- ============================================================")
    add("-- 本地开发种子数据（由 sql/dev-seed/generate_seed.py 生成，勿手改）")
    add("--")
    add("-- 用途：本地没有真实 COS 时，让界面有可浏览的数据。")
    add("-- 图片走 picture-frontend/public/mock/ 下的同源静态资源，")
    add("-- url/thumbnailUrl 的两档尺寸对应线上「COS + 数据万象」的压缩链路。")
    add("--")
    add("-- 执行前请确保已导入全部建表 DDL，并已执行 migration_add_email.sql。")
    add("-- 执行方式：")
    add("--   mysql -u root -p picture < sql/seed_dev_data.sql")
    add("--")
    add("-- 账号（密码统一 12345678）：")
    add("--   admin  / 管理员")
    add("--   linqi  / 普通用户")
    add("--   chenmo / 普通用户")
    add("--")
    add("-- 警告：脚本开头会清空下列表的数据，仅可在本地开发库执行。")
    add("-- ============================================================")
    add("")
    add("SET NAMES utf8mb4;")
    add("SET FOREIGN_KEY_CHECKS = 0;")
    add("")
    add("-- ---------- 清理（仅本地） ----------")
    for t in ("comments", "like_record", "favorite_record", "userfollows",
              "t_post", "space_user", "picture", "space", "user"):
        add(f"DELETE FROM `{t}`;")
    add("")

    # ---------- 用户 ----------
    add("-- ---------- 用户 ----------")
    add("INSERT INTO `user` (`id`,`userAccount`,`email`,`userPassword`,`userName`,`userAvatar`,"
        "`userProfile`,`personalSign`,`userRole`,`createTime`,`editTime`) VALUES")
    users = [
        (UID_ADMIN, "admin", "admin@nestpic.local", "林栖", "/mock/avatar/a1.jpg",
         "栖图站点管理员，负责内容审核与空间维护。", "让作品被尊重地看见。", "admin",
         "2026-01-12 09:20:00"),
        (UID_A, "linqi", "linqi@nestpic.local", "陈默", "/mock/avatar/a2.jpg",
         "拍城市与日常，偏爱阴天的光。", "慢一点，看清一点。", "user",
         "2026-02-03 14:05:00"),
        (UID_B, "chenmo", "chenmo@nestpic.local", "苏野", "/mock/avatar/a3.jpg",
         None, None, "user", "2026-03-21 20:41:00"),
    ]
    rows = []
    for uid, acc, mail, name, avatar, profile, sign, role, ctime in users:
        rows.append(
            f"  ({uid},{sql_str(acc)},{sql_str(mail)},{sql_str(PWD_HASH)},{sql_str(name)},"
            f"{sql_str(avatar)},{sql_str(profile)},{sql_str(sign)},{sql_str(role)},"
            f"{sql_str(ctime)},{sql_str(ctime)})"
        )
    add(",\n".join(rows) + ";")
    add("")

    # ---------- 空间 ----------
    add("-- ---------- 空间 ----------")
    add("INSERT INTO `space` (`id`,`spaceName`,`spaceLevel`,`maxSize`,`maxCount`,"
        "`totalSize`,`totalCount`,`userId`,`spaceType`,`createTime`,`editTime`) VALUES")
    add(f"  ({SPACE_PRIVATE},'陈默的私有空间',0,{100*1024*1024},100,0,0,{UID_A},0,'2026-02-04 10:00:00','2026-02-04 10:00:00'),")
    add(f"  ({SPACE_TEAM},'栖图选片组',1,{1024*1024*1024},1000,0,0,{UID_ADMIN},1,'2026-02-18 16:30:00','2026-02-18 16:30:00');")
    add("")
    add("-- ---------- 空间成员 ----------")
    add("INSERT INTO `space_user` (`spaceId`,`userId`,`spaceRole`,`createTime`) VALUES")
    add(f"  ({SPACE_TEAM},{UID_ADMIN},'admin','2026-02-18 16:30:00'),")
    add(f"  ({SPACE_TEAM},{UID_A},'editor','2026-02-19 09:12:00'),")
    add(f"  ({SPACE_TEAM},{UID_B},'viewer','2026-02-20 11:48:00');")
    add("")

    # ---------- 图片 ----------
    add("-- ---------- 图片 ----------")
    add("-- 含刻意构造的脏数据：超长标题、超长标签、5:1 与 1:5 极端比例、")
    add("-- 空简介/空分类/空标签/空主色调、待审核与已拒绝、禁止点赞/评论。")
    add("INSERT INTO `picture` (`id`,`url`,`thumbnailUrl`,`name`,`introduction`,`category`,`tags`,"
        "`picSize`,`picWidth`,`picHeight`,`picScale`,`picFormat`,`picColor`,`userId`,`spaceId`,"
        "`reviewStatus`,`reviewMessage`,`reviewerId`,`reviewTime`,"
        "`likeCount`,`commentCount`,`favoriteCount`,`viewCount`,`shareCount`,"
        "`allowLike`,`allowComment`,`allowCollect`,`allowShare`,`hotScore`,"
        "`createTime`,`editTime`) VALUES")

    LONG_NAME = "关于城市边缘那段被反复拍摄却始终没能拍好的堤岸以及傍晚六点四十分的光线记录之四"
    LONG_TAG = "一个非常长的标签用来验证标签在卡片与详情页里的截断与换行表现"

    pic_rows = []
    pic_meta = []  # (pid, owner, review, spaceId) 供社交数据引用
    for photo in photos:
        pid = PIC_ID_BASE + photo.idx + 1
        owner = [UID_ADMIN, UID_A, UID_B][photo.idx % 3]
        category = CATEGORIES[photo.idx % len(CATEGORIES)]
        tags = list(photo.tags)
        name = title_for(photo)
        intro = INTROS[photo.idx % len(INTROS)]
        color = photo.color
        space_id = "NULL"
        review, review_msg, reviewer, review_time = 1, "管理员操作通过", UID_ADMIN, "2026-04-02 10:00:00"
        allow_like, allow_comment = 1, 1

        # --- 脏数据注入 ---
        if photo.idx == 0:
            name = LONG_NAME
        if photo.idx == 1:
            tags = tags + [LONG_TAG]
        if photo.idx == 3:
            intro, category, tags, color = None, None, [], None
        if photo.idx == 4:
            review, review_msg, reviewer, review_time = 0, None, None, None
        if photo.idx == 7:
            review, review_msg = 2, "画面含有无法识别的水印，请重新上传"
        if photo.idx == 9:
            allow_like = 0
        if photo.idx == 10:
            allow_comment = 0
        if photo.idx == 2:
            name = "五比一的横幅测试"
        if photo.idx == 5:
            name = "一比五的竖幅测试"
        # 最后 4 张放进空间，用于空间详情页
        if photo.idx >= len(photos) - 4:
            space_id = str(SPACE_TEAM if photo.idx % 2 == 0 else SPACE_PRIVATE)
            owner = UID_ADMIN if space_id == str(SPACE_TEAM) else UID_A

        tags_json = None if not tags else "[" + ",".join(f'"{t}"' for t in tags) + "]"
        scale = round(photo.width / photo.height, 4)
        likes = (photo.idx * 7) % 43
        comments_n = (photo.idx * 3) % 5
        favs = (photo.idx * 5) % 29
        views = 40 + (photo.idx * 37) % 900
        shares = (photo.idx * 2) % 9
        hot = round(likes * 2 + favs * 3 + views * 0.1, 2)
        day = 1 + (photo.idx % 27)
        ctime = f"2026-04-{day:02d} {8 + photo.idx % 12:02d}:{(photo.idx * 7) % 60:02d}:00"

        pic_rows.append(
            f"  ({pid},'/mock/full/{photo.slug}.jpg','/mock/thumb/{photo.slug}.jpg',"
            f"{sql_str(name)},{sql_str(intro)},{sql_str(category)},{sql_str(tags_json)},"
            f"{photo.size},{photo.width},{photo.height},{scale},'jpg',{sql_str(color)},"
            f"{owner},{space_id},{review},{sql_str(review_msg)},"
            f"{reviewer if reviewer else 'NULL'},{sql_str(review_time)},"
            f"{likes},{comments_n},{favs},{views},{shares},"
            f"{allow_like},{allow_comment},1,1,{hot},{sql_str(ctime)},{sql_str(ctime)})"
        )
        pic_meta.append((pid, owner, review, space_id))
    add(",\n".join(pic_rows) + ";")
    add("")

    # 公共图库里已过审的图片，作为社交数据的目标
    public_passed = [(pid, owner) for pid, owner, review, sp in pic_meta
                     if review == 1 and sp == "NULL"]

    # ---------- 关注 ----------
    add("-- ---------- 关注关系（含互关） ----------")
    add("INSERT INTO `userfollows` (`followerId`,`followingId`,`followStatus`,`isMutual`,`createTime`) VALUES")
    add(f"  ({UID_A},{UID_ADMIN},1,1,'2026-03-01 09:00:00'),")
    add(f"  ({UID_ADMIN},{UID_A},1,1,'2026-03-01 09:30:00'),")
    add(f"  ({UID_B},{UID_ADMIN},1,0,'2026-03-22 21:00:00'),")
    add(f"  ({UID_B},{UID_A},1,0,'2026-03-22 21:05:00');")
    add("")

    # ---------- 点赞 / 收藏 ----------
    add("-- ---------- 点赞（targetType=1 图片） ----------")
    like_rows = []
    for n, (pid, owner) in enumerate(public_passed[:12]):
        actor = UID_B if owner != UID_B else UID_A
        t = f"2026-04-{10 + n % 18:02d} 12:{n * 4 % 60:02d}:00"
        like_rows.append(
            f"  ({actor},{pid},1,{owner},1,{sql_str(t)},{sql_str(t)},1)"
        )
    add("INSERT INTO `like_record` (`userId`,`targetId`,`targetType`,`targetUserId`,"
        "`isLiked`,`firstLikeTime`,`lastLikeTime`,`isRead`) VALUES")
    add(",\n".join(like_rows) + ";")
    add("")

    add("-- ---------- 收藏（targetType=1 图片） ----------")
    fav_rows = []
    for n, (pid, owner) in enumerate(public_passed[:9]):
        actor = UID_A if owner != UID_A else UID_B
        t = f"2026-04-{12 + n % 16:02d} 19:{n * 6 % 60:02d}:00"
        fav_rows.append(
            f"  ({actor},{pid},1,{owner},1,{sql_str(t)},1,{sql_str(t)})"
        )
    add("INSERT INTO `favorite_record` (`userId`,`targetId`,`targetType`,`targetUserId`,"
        "`isFavorite`,`favoriteTime`,`isRead`,`createTime`) VALUES")
    add(",\n".join(fav_rows) + ";")
    add("")

    # ---------- 评论 ----------
    add("-- ---------- 评论（含超长内容与一条回复） ----------")
    texts = [
        "光线处理得很舒服，尤其是暗部的层次。",
        "请问是什么机身拍的？",
        "构图我很喜欢，留白恰到好处。",
        "这种阴天的灰调很难拍，控制得不错。",
        "收藏了，谢谢分享。",
        "说实话第一眼没看出主体在哪，但多看几秒之后反而觉得这种不确定性是有意思的，"
        "它把观看的节奏交回给了看的人，而不是由画面直接给出答案，"
        "这一点在如今这种追求即时可读性的环境里其实挺少见的，值得多看几遍。",
    ]
    cmt_rows = []
    cid = 50001
    first_pid = None
    for n, (pid, owner) in enumerate(public_passed[:6]):
        actor = UID_B if owner != UID_B else UID_A
        t = f"2026-04-{14 + n:02d} 21:{n * 9 % 60:02d}:00"
        cmt_rows.append(
            f"  ({cid},{actor},{pid},1,{owner},{sql_str(texts[n % len(texts)])},"
            f"NULL,NULL,NULL,{n % 4},0,'上海',1,{sql_str(t)})"
        )
        if first_pid is None:
            first_pid, first_cid, first_actor = pid, cid, actor
        cid += 1
    # 一条针对首条评论的回复
    cmt_rows.append(
        f"  ({cid},{UID_ADMIN},{first_pid},1,{first_actor},'谢谢，这张确实等了挺久。',"
        f"{first_cid},{first_cid},{first_actor},0,0,'杭州',1,'2026-04-15 09:10:00')"
    )
    add("INSERT INTO `comments` (`commentId`,`userId`,`targetId`,`targetType`,`targetUserId`,"
        "`content`,`parentCommentId`,`rootCommentId`,`replyToUserId`,`likeCount`,`dislikeCount`,"
        "`location`,`isRead`,`createTime`) VALUES")
    add(",\n".join(cmt_rows) + ";")
    add("")

    # ---------- 帖子 ----------
    add("-- ---------- 社区帖子 ----------")
    add("-- status 必须为 1（已发布）：PostServiceImpl 的列表查询带 eq(status, 1)，")
    add("-- status=0 的帖子不会出现在社区 feed 里。")
    post_imgs = [f"/mock/full/{p.slug}.jpg" for p in photos[:6]]
    posts = [
        (POST_ID_BASE + 1, UID_ADMIN,
         "整理了一批阴天拍的片子，统一做了降饱和处理。比起晴天，阴天的灰阶更容易拉开层次。",
         [post_imgs[0], post_imgs[1], post_imgs[2]], ["日常", "后期"], "杭州", 0),
        (POST_ID_BASE + 2, UID_A,
         "问一个问题：你们拍街头的时候会先想好构图再等人进画面，还是看到人再抬手？",
         [], ["街拍", "讨论"], "上海", 0),
        (POST_ID_BASE + 3, UID_B,
         "第一次用这个站，界面挺安静的，喜欢这种不吵的感觉。",
         [post_imgs[3]], ["新人"], None, 0),
        (POST_ID_BASE + 4, UID_A,
         "这条设为仅自己可见，用来测试可见性。",
         [post_imgs[4], post_imgs[5]], ["测试"], None, 2),
    ]
    post_rows = []
    for pid, uid, content, imgs, tags, loc, visibility in posts:
        imgs_json = None if not imgs else "[" + ",".join(f'"{u}"' for u in imgs) + "]"
        tags_json = "[" + ",".join(f'"{t}"' for t in tags) + "]"
        n = pid - POST_ID_BASE
        post_rows.append(
            f"  ({pid},{uid},{sql_str(content)},{sql_str(imgs_json)},{sql_str(tags_json)},"
            f"{sql_str(loc)},{visibility},1,1,1,{n * 6},{n % 3},{n * 2},{50 + n * 31},{n},"
            f"{n * 9.5},1,'管理员操作通过',{UID_ADMIN},'2026-04-20 10:00:00',1,"
            f"'2026-04-{18 + n:02d} 15:{n * 13 % 60:02d}:00')"
        )
    add("INSERT INTO `t_post` (`id`,`userId`,`content`,`imageUrls`,`tags`,`location`,`visibility`,"
        "`allowComment`,`allowLike`,`allowCollect`,`likeCount`,`commentCount`,`favoriteCount`,"
        "`viewCount`,`shareCount`,`hotScore`,`reviewStatus`,`reviewMessage`,`reviewerId`,"
        "`reviewTime`,`status`,`createTime`) VALUES")
    add(",\n".join(post_rows) + ";")
    add("")

    # ---------- 回填计数，保证与明细一致 ----------
    add("-- ---------- 用明细回填计数字段，避免列表与详情数字不一致 ----------")
    add("UPDATE `picture` p SET")
    add("  p.`likeCount`     = (SELECT COUNT(*) FROM `like_record` r")
    add("                        WHERE r.`targetId` = p.`id` AND r.`targetType` = 1 AND r.`isLiked` = 1),")
    add("  p.`favoriteCount` = (SELECT COUNT(*) FROM `favorite_record` f")
    add("                        WHERE f.`targetId` = p.`id` AND f.`targetType` = 1")
    add("                          AND f.`isFavorite` = 1 AND f.`isDelete` = 0),")
    add("  p.`commentCount`  = (SELECT COUNT(*) FROM `comments` c")
    add("                        WHERE c.`targetId` = p.`id` AND c.`targetType` = 1 AND c.`isDelete` = 0);")
    add("")
    add("-- ---------- 回填空间用量 ----------")
    add("UPDATE `space` s SET")
    add("  s.`totalSize`  = COALESCE((SELECT SUM(p.`picSize`) FROM `picture` p")
    add("                              WHERE p.`spaceId` = s.`id` AND p.`isDelete` = 0), 0),")
    add("  s.`totalCount` = COALESCE((SELECT COUNT(*) FROM `picture` p")
    add("                              WHERE p.`spaceId` = s.`id` AND p.`isDelete` = 0), 0);")
    add("")
    add("SET FOREIGN_KEY_CHECKS = 1;")
    add("")
    return "\n".join(L)


def main() -> None:
    photos = build_images()
    OUT_SQL.write_text(build_sql(photos), encoding="utf-8")

    full_bytes = sum((OUT_MOCK / "full" / f"{p.slug}.jpg").stat().st_size for p in photos)
    thumb_bytes = sum((OUT_MOCK / "thumb" / f"{p.slug}.jpg").stat().st_size for p in photos)
    print(f"图片      : {len(photos)} 张")
    print(f"  full/   : {full_bytes / 1024 / 1024:.1f} MB (宽 {FULL_W})")
    print(f"  thumb/  : {thumb_bytes / 1024 / 1024:.1f} MB (宽 {THUMB_W})")
    print(f"  avatar/ : 3 张 {AVATAR_PX}x{AVATAR_PX}")
    print(f"输出目录  : {OUT_MOCK}")
    print(f"种子 SQL  : {OUT_SQL}")
    wide = [p.slug for p in photos if p.crop == "pano"]
    tall = [p.slug for p in photos if p.crop == "strip"]
    print(f"极端比例  : 5:1 -> {wide}, 1:5 -> {tall}")


if __name__ == "__main__":
    main()
