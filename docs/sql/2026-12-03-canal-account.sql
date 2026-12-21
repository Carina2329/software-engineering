-- Local-only template.
-- Render __CANAL_DB_PASSWORD__ from an environment variable before execution.
-- Never commit the rendered password.

CREATE USER IF NOT EXISTS 'canal'@'%' IDENTIFIED BY '__CANAL_DB_PASSWORD__';
ALTER USER 'canal'@'%' IDENTIFIED BY '__CANAL_DB_PASSWORD__';

GRANT SELECT ON contest_db.* TO 'canal'@'%';
GRANT REPLICATION SLAVE, REPLICATION CLIENT ON *.* TO 'canal'@'%';

FLUSH PRIVILEGES;
