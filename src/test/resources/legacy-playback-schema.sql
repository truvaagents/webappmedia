CREATE SEQUENCE hibernate_sequence START WITH 100 INCREMENT BY 1;

CREATE TABLE video_playback (
    id BIGINT NOT NULL PRIMARY KEY,
    file_sequence BIGINT,
    last_played TIMESTAMP
);
