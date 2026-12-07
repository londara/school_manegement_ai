-- req: S1-T03, ADR-004 §2.2 #1 — local PostgreSQL 18 on Windows (no Docker).
-- Creates the database "sms" and the two roles:
--   sms_owner — owns the objects, runs Flyway migrations
--   sms_app   — used by the application, data access only (granted by migration V60)
--
-- Run once as the PostgreSQL superuser, choosing your own LOCAL passwords:
--   "C:\Program Files\PostgreSQL\18\bin\psql.exe" -U postgres -h localhost ^
--       -v owner_pw=YOUR_OWNER_PASSWORD -v app_pw=YOUR_APP_PASSWORD -f init-db.sql
-- Passwords are passed on the command line, never stored in this file.

\set ON_ERROR_STOP on

create role sms_owner login password :'owner_pw';
create role sms_app   login password :'app_pw';
create database sms owner sms_owner encoding 'UTF8' template template0;

\connect sms
alter schema public owner to sms_owner;
revoke create on schema public from public;
