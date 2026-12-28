-- ريموتات تُضاف من لوحة التحكم. نفس النوع والماركة والموديل في مكتبة التطبيق يُستبدل بها.
CREATE TABLE remotes (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  kind TEXT NOT NULL,
  brand TEXT NOT NULL,
  model TEXT NOT NULL,
  ir TEXT NOT NULL,
  buttons INTEGER NOT NULL,
  enabled INTEGER NOT NULL DEFAULT 1,
  updated_at INTEGER NOT NULL,
  UNIQUE (kind, brand, model)
) STRICT;

-- كل حفظ نسخة جديدة كاملة. آخر نسخة هي المنشورة، والرجوع ينسخ القديمة فوقها.
CREATE TABLE content_versions (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  at INTEGER NOT NULL,
  note TEXT NOT NULL DEFAULT '',
  body TEXT NOT NULL
) STRICT;
