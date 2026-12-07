-- 0004_collections.sql  收藏与播放历史
-- 两张表都以 user_id（用户名）为键：token 里带的就是用户名，
-- 不用再查一次 users 拿 id，也方便直接看库排查。

CREATE TABLE IF NOT EXISTS favorites (
    user_id    TEXT   NOT NULL,
    track_id   BIGINT NOT NULL REFERENCES tracks (id) ON DELETE CASCADE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, track_id)
);

-- 「我的喜欢」按收藏时间倒序翻页
CREATE INDEX IF NOT EXISTS idx_favorites_user_time ON favorites (user_id, created_at DESC);

-- 播放历史。每次起播记一条，同一首歌 30 秒内的重复上报会在写入时合并，
-- 避免拖动进度条把历史刷成一串重复。
CREATE TABLE IF NOT EXISTS play_history (
    id          BIGSERIAL PRIMARY KEY,
    user_id     TEXT   NOT NULL,
    track_id    BIGINT NOT NULL REFERENCES tracks (id) ON DELETE CASCADE,
    position_ms INTEGER NOT NULL DEFAULT 0,
    played_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_history_user_time ON play_history (user_id, played_at DESC);
CREATE INDEX IF NOT EXISTS idx_history_track ON play_history (track_id);
