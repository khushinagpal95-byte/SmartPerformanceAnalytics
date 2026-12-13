The Java program applies these migrations AUTOMATICALLY when it connects (class DatabaseMigrator) and records
them in the table schema_version, so each one runs only once. These .sql files are the same statements for
people who want to run them by hand:   mysql -u root -p smart_analytics < database/migrations/V2__add_parent_details.sql
Nothing here drops a table or deletes data.
