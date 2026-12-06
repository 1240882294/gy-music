-- 0001_init.sql  幂等，可重复执行

CREATE TABLE IF NOT EXISTS settings (
    key        TEXT PRIMARY KEY,
    value      JSONB NOT NULL DEFAULT '{}'::jsonb,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS tracks (
    id          BIGSERIAL PRIMARY KEY,
    path        TEXT NOT NULL UNIQUE,          -- 相对 MUSIC_DIR 的路径
    title       TEXT NOT NULL,
    artist      TEXT NOT NULL DEFAULT '',
    album       TEXT NOT NULL DEFAULT '',
    format      TEXT NOT NULL DEFAULT '',
    size_bytes  BIGINT NOT NULL DEFAULT 0,
    duration_ms INTEGER NOT NULL DEFAULT 0,
    mtime       TIMESTAMPTZ,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_tracks_artist ON tracks (artist);
CREATE INDEX IF NOT EXISTS idx_tracks_album  ON tracks (album);
CREATE INDEX IF NOT EXISTS idx_tracks_title  ON tracks (lower(title));

-- 播放事件：M0 先建表，M2 由客户端上报、rec-engine 消费
CREATE TABLE IF NOT EXISTS play_events (
    id          BIGSERIAL PRIMARY KEY,
    user_id     TEXT NOT NULL DEFAULT 'default',
    track_id    BIGINT REFERENCES tracks (id) ON DELETE SET NULL,
    event_type  TEXT NOT NULL,                 -- start|p25|p50|p75|complete|skip|like|unlike
    position_ms INTEGER NOT NULL DEFAULT 0,
    device      TEXT NOT NULL DEFAULT '',
    context     JSONB NOT NULL DEFAULT '{}'::jsonb,
    client_id   TEXT,                          -- 客户端幂等键
    ts          TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX IF NOT EXISTS uniq_play_events_client
    ON play_events (client_id) WHERE client_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_play_events_ts ON play_events (ts DESC);

-- 歌曲特征：M2 由 rec-engine 写入，embedding 用 pgvector
CREATE TABLE IF NOT EXISTS track_features (
    track_id  BIGINT PRIMARY KEY REFERENCES tracks (id) ON DELETE CASCADE,
    bpm       REAL,
    energy    REAL,
    embedding JSONB,                           -- 先用 JSONB，装 pgvector 后改 vector(512)
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- 下载任务投影：真相源在 SQMusic，这里只存快照便于列表展示
CREATE TABLE IF NOT EXISTS download_task (
    external_id TEXT PRIMARY KEY,
    title       TEXT NOT NULL DEFAULT '',
    artist      TEXT NOT NULL DEFAULT '',
    album       TEXT NOT NULL DEFAULT '',
    source      TEXT NOT NULL DEFAULT '',
    status      TEXT NOT NULL DEFAULT 'unknown',
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
