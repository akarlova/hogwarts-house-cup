-- Run with psql as hogwarts_app, connected to postgres with autocommit enabled.
-- For each new role, use psql's \password command, then ALTER ROLE <role> LOGIN.
-- Existing role passwords, database ownership, and objects are preserved.
\set ON_ERROR_STOP on

SELECT format(
    'CREATE ROLE %I NOLOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT NOREPLICATION NOBYPASSRLS',
    requested.role_name
)
FROM (VALUES ('hogwarts_dev'), ('hogwarts_test'), ('hogwarts_prod')) AS requested(role_name)
WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = requested.role_name)
\gexec

SELECT format('CREATE DATABASE %I OWNER hogwarts_app', requested.database_name)
FROM (VALUES ('hogwarts_house_cup'), ('hogwarts_house_cup_test'), ('hogwarts_house_cup_prod'))
    AS requested(database_name)
WHERE NOT EXISTS (SELECT 1 FROM pg_database WHERE datname = requested.database_name)
\gexec

BEGIN;
REVOKE CONNECT ON DATABASE hogwarts_house_cup, hogwarts_house_cup_test, hogwarts_house_cup_prod
    FROM PUBLIC, hogwarts_dev, hogwarts_test, hogwarts_prod;
GRANT CONNECT ON DATABASE hogwarts_house_cup TO hogwarts_dev;
GRANT CONNECT ON DATABASE hogwarts_house_cup_test TO hogwarts_test;
GRANT CONNECT ON DATABASE hogwarts_house_cup_prod TO hogwarts_prod;
COMMIT;

\connect hogwarts_house_cup
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
GRANT USAGE, CREATE ON SCHEMA public TO hogwarts_dev;

\connect hogwarts_house_cup_test
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
GRANT USAGE, CREATE ON SCHEMA public TO hogwarts_test;

\connect hogwarts_house_cup_prod
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
GRANT USAGE, CREATE ON SCHEMA public TO hogwarts_prod;
