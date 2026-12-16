CREATE TABLE m_pallet (
  id INTEGER PRIMARY KEY,
  sscc TEXT NOT NULL,
  epn TEXT NOT NULL,
  description TEXT NOT NULL,
  lot TEXT NOT NULL,
  opened_at TEXT NOT NULL,
  closed_at TEXT
);
CREATE TABLE m_box (
  id INTEGER PRIMARY KEY,
  pallet_id INTEGER NOT NULL,
  serial TEXT NOT NULL,
  label_id TEXT NOT NULL,
  net_lb TEXT NOT NULL,
  printed_at TEXT NOT NULL
);
