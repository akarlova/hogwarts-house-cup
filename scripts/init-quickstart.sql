\set ON_ERROR_STOP on
\getenv app_password QUICKSTART_DB_PASSWORD

CREATE ROLE hogwarts_prod LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE PASSWORD :'app_password';
\unset app_password
CREATE DATABASE hogwarts_house_cup_prod OWNER hogwarts_prod;
REVOKE CONNECT ON DATABASE hogwarts_house_cup_prod FROM PUBLIC;
