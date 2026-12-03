# Schema migrations

Flyway applies the files in this folder, in version order, when the API starts.

To change the schema, add the next file here, for example:

    V3__add_instructor_languages.sql

    ALTER TABLE accounts_instructor ADD COLUMN languages TEXT NOT NULL DEFAULT '';

Rules:

- Use the next free version number. `V1` and `V2` are Java migrations in
  `com.dmc.lplates.database.migration`; they bring older databases up to date.
- Never edit or delete a migration that has already run anywhere. Add a new one instead.
- Do not change the database by hand or from another program.

For a new instructor profile field, also add the field to `Instructor.java` and one line to
`FIELDS` in `InstructorRepositoryHandler.java`.
