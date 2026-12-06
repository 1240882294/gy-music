-- 音频元数据：标签、内嵌封面、时长
-- 这些都是"锦上添花"的字段，全部给默认值，老数据不用回填也能正常查询。

ALTER TABLE tracks ADD COLUMN IF NOT EXISTS album_artist TEXT   NOT NULL DEFAULT '';
ALTER TABLE tracks ADD COLUMN IF NOT EXISTS genre        TEXT   NOT NULL DEFAULT '';
ALTER TABLE tracks ADD COLUMN IF NOT EXISTS track_no     INT    NOT NULL DEFAULT 0;
ALTER TABLE tracks ADD COLUMN IF NOT EXISTS disc_no      INT    NOT NULL DEFAULT 0;
ALTER TABLE tracks ADD COLUMN IF NOT EXISTS year         INT    NOT NULL DEFAULT 0;

-- 指向 covers 表的短哈希。空串表示这首歌没有内嵌封面，
-- 此时 /api/v1/cover/{id} 会退回去找同目录的 cover.jpg。
ALTER TABLE tracks ADD COLUMN IF NOT EXISTS cover_hash   TEXT   NOT NULL DEFAULT '';

-- 元数据解析的版本号。老库升级上来时这一列是 0，
-- 扫描会因此忽略 mtime 全量重解析一次，把时长和封面补上；
-- 之后文件没变就继续走增量。
ALTER TABLE tracks ADD COLUMN IF NOT EXISTS meta_version INT    NOT NULL DEFAULT 0;

CREATE INDEX IF NOT EXISTS idx_tracks_cover ON tracks (cover_hash)
    WHERE cover_hash <> '';

-- 封面按内容哈希去重：同一张专辑的多首歌共用一行。
-- 存库而不是存文件，是为了不额外挂一个可写卷——NAS 上少一个目录就少一个坑，
-- 而且封面会跟着 pgdata 一起备份。
CREATE TABLE IF NOT EXISTS covers (
    hash       TEXT PRIMARY KEY,
    mime       TEXT NOT NULL DEFAULT 'image/jpeg',
    bytes      INT  NOT NULL DEFAULT 0,
    data       BYTEA NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
