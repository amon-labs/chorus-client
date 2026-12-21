CREATE TABLE fixture (content TEXT NOT NULL);
CREATE VIRTUAL TABLE fixture_search USING fts5(content);
