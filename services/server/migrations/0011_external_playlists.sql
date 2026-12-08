-- 0011_external_playlists.sql  外部歌单导入 + 歌单内在线曲目
--
-- 以前 playlist_items 只能放 tracks.id，也就是"服务器硬盘上真有的歌"。
-- 外部导入的歌单绝大多数是流媒体曲目，没有本地文件，硬塞 tracks 会因外键失败。
-- 所以单开一张表：键用 (source, song_id)，元数据随条存，列表不必回源。

CREATE TABLE IF NOT EXISTS playlist_online_items (
    playlist_id BIGINT  NOT NULL REFERENCES playlists (id) ON DELETE CASCADE,
    source      TEXT    NOT NULL,
    song_id     TEXT    NOT NULL,
    title       TEXT    NOT NULL DEFAULT '',
    artist      TEXT    NOT NULL DEFAULT '',
    album       TEXT    NOT NULL DEFAULT '',
    cover       TEXT    NOT NULL DEFAULT '',
    duration_ms BIGINT  NOT NULL DEFAULT 0,
    quality     TEXT    NOT NULL DEFAULT '',
    position    INTEGER NOT NULL DEFAULT 0,
    added_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (playlist_id, source, song_id)
);

CREATE INDEX IF NOT EXISTS idx_playlist_online_order
    ON playlist_online_items (playlist_id, position);

-- 记录歌单从哪来：手工建的、还是从某个平台链入的。
-- origin 存平台标识（qq / kugou / kuwo / netease），source_url 存原始分享链接，
-- 便于"重新导入/更新"时知道该再抓哪个地址。
ALTER TABLE playlists ADD COLUMN IF NOT EXISTS origin     TEXT NOT NULL DEFAULT '';
ALTER TABLE playlists ADD COLUMN IF NOT EXISTS source_url TEXT NOT NULL DEFAULT '';
ALTER TABLE playlists ADD COLUMN IF NOT EXISTS cover      TEXT NOT NULL DEFAULT '';
