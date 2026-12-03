package com.dmc.lplates.database.repository;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Repository;

@Repository
public class AccountArchiveRepository {
    private final String databaseUrl;

    public AccountArchiveRepository(@Value("${app.database.url}") String databaseUrl) {
        this.databaseUrl = databaseUrl;
    }

    public boolean archiveUser(long userId) {
        return transaction(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(
                    "UPDATE accounts_user SET active = 0 WHERE id = ? AND active = 1")) {
                statement.setLong(1, userId);
                if (statement.executeUpdate() == 0) {
                    return false;
                }
            }
            try (PreparedStatement statement = connection.prepareStatement(
                    "UPDATE accounts_instructor SET is_archived = 1, is_available = 0, updated_at = ? "
                            + "WHERE user_id = ?")) {
                statement.setTimestamp(1, new Timestamp(System.currentTimeMillis()));
                statement.setLong(2, userId);
                statement.executeUpdate();
            }
            return true;
        });
    }

    public boolean archiveInstructor(long instructorId) {
        return transaction(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(
                    "UPDATE accounts_instructor SET is_archived = 1, is_available = 0, updated_at = ? "
                            + "WHERE id = ? AND is_archived = 0")) {
                statement.setTimestamp(1, new Timestamp(System.currentTimeMillis()));
                statement.setLong(2, instructorId);
                return statement.executeUpdate() > 0;
            }
        });
    }

    private boolean transaction(ArchiveOperation operation) {
        try (Connection connection = DriverManager.getConnection(databaseUrl)) {
            connection.setAutoCommit(false);
            try {
                boolean archived = operation.run(connection);
                connection.commit();
                return archived;
            } catch (SQLException | RuntimeException exception) {
                try {
                    connection.rollback();
                } catch (SQLException rollbackError) {
                    exception.addSuppressed(rollbackError);
                }
                throw exception;
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Could not archive account/profile", exception);
        }
    }

    @FunctionalInterface
    private interface ArchiveOperation {
        boolean run(Connection connection) throws SQLException;
    }
}
