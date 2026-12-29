ALTER TABLE member ADD COLUMN is_guest BOOLEAN NOT NULL DEFAULT FALSE;

CREATE TABLE guest_demo_refresh (
    id TINYINT NOT NULL PRIMARY KEY CHECK (id = 1),
    last_refreshed_on DATE NULL
) ENGINE = InnoDB;

INSERT INTO guest_demo_refresh (id) VALUES (1);