-- 0006_online.sql  网络歌曲收藏
-- 在线歌没有 tracks 记录（id 是客户端按 "source:id" 算出来的哈希，可能为负），
-- 直接写 favorites 会因外键失败或 JOIN 不到而不显示，所以单开一张表。
-- 元数据随收藏一起存：列表不必回源，上游下架了也还看得见自己收藏过什么。

CREATE TABLE IF NOT EXISTS online_favorites (
    user_id     TEXT   NOT NULL,
    source      TEXT   NOT NULL,
    song_id     TEXT   NOT NULL,
    title       TEXT   NOT NULL DEFAULT '',
    artist      TEXT   NOT NULL DEFAULT '',
    album       TEXT   NOT NULL DEFAULT '',
    cover       TEXT   NOT NULL DEFAULT '',
    duration_ms BIGINT NOT NULL DEFAULT 0,
    quality     TEXT   NOT NULL DEFAULT '',
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, source, song_id)
);

CREATE INDEX IF NOT EXISTS idx_online_fav_user_time
    ON online_favorites (user_id, created_at DESC);
