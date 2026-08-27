ALTER TABLE teachers DROP FOREIGN KEY fk_teachers_account;
ALTER TABLE teachers DROP INDEX uk_teachers_account;
ALTER TABLE teachers DROP COLUMN account_id;

DROP TABLE account_personas;
DROP TABLE oauth_identities;
DROP TABLE accounts;
