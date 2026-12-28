CREATE TABLE devices (
  id TEXT PRIMARY KEY,
  support_code TEXT NOT NULL UNIQUE,
  created_at INTEGER NOT NULL,
  last_seen_at INTEGER NOT NULL,
  trial_ends_at INTEGER NOT NULL,
  granted_until INTEGER,
  app_version INTEGER NOT NULL DEFAULT 0
) STRICT;
CREATE INDEX devices_created ON devices (created_at DESC, id);

-- token_hash هو المفتاح، والتوكن نفسه محفوظ لأن Google تطلبه في كل استعلام.
CREATE TABLE purchases (
  token_hash TEXT PRIMARY KEY,
  token TEXT NOT NULL,
  product_id TEXT NOT NULL,
  base_plan TEXT NOT NULL DEFAULT '',
  state TEXT NOT NULL,
  expires_at INTEGER NOT NULL,
  auto_renew INTEGER NOT NULL DEFAULT 0,
  is_test INTEGER NOT NULL DEFAULT 0,
  created_at INTEGER NOT NULL,
  checked_at INTEGER NOT NULL
) STRICT;
CREATE INDEX purchases_expiry ON purchases (expires_at);

-- الاشتراك تابع لحساب Google، فممكن يعمل على أكثر من موبايل لنفس المستخدم.
CREATE TABLE purchase_devices (
  token_hash TEXT NOT NULL REFERENCES purchases (token_hash) ON DELETE CASCADE,
  device_id TEXT NOT NULL REFERENCES devices (id) ON DELETE CASCADE,
  linked_at INTEGER NOT NULL,
  PRIMARY KEY (token_hash, device_id)
) STRICT;
CREATE INDEX purchase_devices_device ON purchase_devices (device_id);

CREATE TABLE daily (
  day TEXT PRIMARY KEY,
  new_devices INTEGER NOT NULL DEFAULT 0,
  active_devices INTEGER NOT NULL DEFAULT 0
) STRICT;

CREATE TABLE events (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  at INTEGER NOT NULL,
  kind TEXT NOT NULL,
  device_id TEXT,
  detail TEXT NOT NULL DEFAULT ''
) STRICT;
CREATE INDEX events_device ON events (device_id, id DESC);

CREATE TABLE config (key TEXT PRIMARY KEY, value TEXT NOT NULL) STRICT;
CREATE TABLE login_failures (ip_hash TEXT NOT NULL, at INTEGER NOT NULL) STRICT;
CREATE INDEX login_failures_ip ON login_failures (ip_hash, at);
