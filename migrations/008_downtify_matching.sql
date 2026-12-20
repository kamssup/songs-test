-- Downtify imports: a second, simpler search when Downtify finds no match, and the video Songs picked.
-- search_step: 0 = Downtify's own search, 1 = Songs is searching again, 2 = Songs searched again.
ALTER TABLE downtify_imports ADD COLUMN search_step INTEGER NOT NULL DEFAULT 0;
ALTER TABLE downtify_imports ADD COLUMN youtube_id TEXT;
-- How many times Songs gave a song back to Downtify after Downtify restarted and forgot it.
ALTER TABLE downtify_imports ADD COLUMN resent INTEGER NOT NULL DEFAULT 0;
