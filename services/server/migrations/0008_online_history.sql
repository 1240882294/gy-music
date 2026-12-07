-- 0008_online_history.sql  在线播放历史
-- play_history 的主键是 tracks.id，网络歌没有曲库记录（id 是客户端算的负哈希），
-- 记不进去。而「猜你想听」要看在线听了什么，所以单开一张：
-- 与 online_favorites 一样把元数据一起存下来，推荐时不必回源。

CREATE TABLE IF NOT EXISTS online_history (
    id          BIGSERIAL PRIMARY KEY,
    user_id     TEXT   NOT NULL,
    source      TEXT   NOT NULL,
    song_id     TEXT   NOT NULL,
    title       TEXT   NOT NULL DEFAULT '',
    artist      TEXT   NOT NULL DEFAULT '',
    album       TEXT   NOT NULL DEFAULT '',
    cover       TEXT   NOT NULL DEFAULT '',
    duration_ms BIGINT NOT NULL DEFAULT 0,
    played_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_online_history_user_time
    ON online_history (user_id, played_at DESC);
CREATE INDEX IF NOT EXISTS idx_online_history_user_song
    ON online_history (user_id, source, song_id, played_at DESC);
