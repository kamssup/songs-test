-- Shuffle in a Jam: 0 off, 1 shuffle, 2 smart shuffle (shuffle.py), the same as a player's.
ALTER TABLE jam_rooms ADD COLUMN shuffle INTEGER NOT NULL DEFAULT 0;
