-- 0005_playlists.sql  歌单
-- 与收藏一样以用户名作键；position 保留手工排序，重新排序时整段重写。

CREATE TABLE IF NOT EXISTS playlists (
    id          BIGSERIAL PRIMARY KEY,
    user_id     TEXT NOT NULL,
    name        TEXT NOT NULL,
    description TEXT NOT NULL DEFAULT '',
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- 同一用户下不允许重名，避免"新建歌单"连点两次出现两个同名列表。
CREATE UNIQUE INDEX IF NOT EXISTS uniq_playlists_user_name
    ON playlists (user_id, lower(name));

CREATE TABLE IF NOT EXISTS playlist_items (
    playlist_id BIGINT  NOT NULL REFERENCES playlists (id) ON DELETE CASCADE,
    track_id    BIGINT  NOT NULL REFERENCES tracks (id) ON DELETE CASCADE,
    position    INTEGER NOT NULL DEFAULT 0,
    added_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (playlist_id, track_id)
);

CREATE INDEX IF NOT EXISTS idx_playlist_items_order
    ON playlist_items (playlist_id, position);
