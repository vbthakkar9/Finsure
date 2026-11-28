-- Finsure database bootstrap. Run as a PostgreSQL superuser:
--   psql -U postgres -h localhost -v app_password=change-me -f create-databases.sql
-- Creates the application role (finsure) and the dev/test databases. Safe to re-run.
-- If app_password is not supplied, the development default "finsure" is used.
-- NEVER use the default password in production.
\set ON_ERROR_STOP on
\if :{?app_password}
\else
  \set app_password finsure
\endif

SELECT format('CREATE ROLE finsure LOGIN PASSWORD %L', :'app_password')
WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'finsure') \gexec

SELECT 'CREATE DATABASE finsure_dev OWNER finsure ENCODING ''UTF8'''
WHERE NOT EXISTS (SELECT 1 FROM pg_database WHERE datname = 'finsure_dev') \gexec

SELECT 'CREATE DATABASE finsure_test OWNER finsure ENCODING ''UTF8'''
WHERE NOT EXISTS (SELECT 1 FROM pg_database WHERE datname = 'finsure_test') \gexec
