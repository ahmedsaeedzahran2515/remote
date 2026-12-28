-- عدّادات مجمّعة لنتائج تجربة الريموتات. لا يوجد أي رابط بجهاز أو بشخص.
CREATE TABLE results (
  kind TEXT NOT NULL,
  brand TEXT NOT NULL,
  remote TEXT NOT NULL,
  worked INTEGER NOT NULL DEFAULT 0,
  failed INTEGER NOT NULL DEFAULT 0,
  PRIMARY KEY (kind, brand, remote)
) STRICT;
