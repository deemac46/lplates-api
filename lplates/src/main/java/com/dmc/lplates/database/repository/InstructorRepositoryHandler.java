package com.dmc.lplates.database.repository;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Repository;
import org.sqlite.SQLiteErrorCode;
import org.sqlite.SQLiteException;

import com.dmc.lplates.database.migration.SchemaMigrator;
import com.dmc.lplates.inbound.dtos.PayoutAccount;
import com.dmc.lplates.inbound.models.Instructor;
import com.dmc.lplates.service.ConflictException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.annotation.PostConstruct;

@Repository
public class InstructorRepositoryHandler implements InstructorRepository {

    // ---- column kinds -------------------------------------------------------

    private interface Kind<T> {
        void bind(PreparedStatement statement, int index, T value) throws SQLException;

        T read(ResultSet row, String column) throws SQLException;
    }

    private record Field<T>(String column, Kind<T> kind, Function<Instructor, T> get,
                            BiConsumer<Instructor, T> set, T insertDefault, boolean editable) {

        void bind(PreparedStatement statement, int index, Instructor source, boolean applyDefault) throws SQLException {
            T value = get.apply(source);
            kind.bind(statement, index, value == null && applyDefault ? insertDefault : value);
        }

        void load(Instructor target, ResultSet row) throws SQLException {
            set.accept(target, kind.read(row, column));
        }

        void merge(Instructor target, Instructor changes) {
            T value = get.apply(changes);
            if (value != null) {
                set.accept(target, value);
            }
        }
    }

    private static <T> Field<T> field(String column, Kind<T> kind, Function<Instructor, T> get,
                                      BiConsumer<Instructor, T> set, T insertDefault, boolean editable) {
        return new Field<>(column, kind, get, set, insertDefault, editable);
    }

    private static final Kind<String> TEXT = new Kind<>() {
        public void bind(PreparedStatement statement, int index, String value) throws SQLException {
            statement.setString(index, value);
        }

        public String read(ResultSet row, String column) throws SQLException {
            return row.getString(column);
        }
    };

    private static final Kind<Integer> INT = new Kind<>() {
        public void bind(PreparedStatement statement, int index, Integer value) throws SQLException {
            statement.setObject(index, value);
        }

        public Integer read(ResultSet row, String column) throws SQLException {
            Double number = REAL.read(row, column);
            return number == null ? null : number.intValue();
        }
    };

    private static final Kind<Double> REAL = new Kind<>() {
        public void bind(PreparedStatement statement, int index, Double value) throws SQLException {
            statement.setObject(index, value);
        }

        public Double read(ResultSet row, String column) throws SQLException {
            Object value = row.getObject(column);
            if (value instanceof Number number) {
                return number.doubleValue();
            }
            try {
                return value == null ? null : Double.valueOf(value.toString().trim());
            } catch (NumberFormatException notNumeric) {
                return null;
            }
        }
    };

    private static final Kind<Boolean> FLAG = new Kind<>() {
        public void bind(PreparedStatement statement, int index, Boolean value) throws SQLException {
            statement.setObject(index, value == null ? null : (value ? 1 : 0));
        }

        public Boolean read(ResultSet row, String column) throws SQLException {
            return row.getInt(column) == 1;
        }
    };

    private static final Kind<BigDecimal> MONEY = new Kind<>() {
        public void bind(PreparedStatement statement, int index, BigDecimal value) throws SQLException {
            statement.setBigDecimal(index, value);
        }

        public BigDecimal read(ResultSet row, String column) throws SQLException {
            return row.getBigDecimal(column);
        }
    };

    private static final Kind<Timestamp> TIME = new Kind<>() {
        public void bind(PreparedStatement statement, int index, Timestamp value) throws SQLException {
            statement.setTimestamp(index, value);
        }

        public Timestamp read(ResultSet row, String column) throws SQLException {
            return row.getTimestamp(column);
        }
    };

    /** Stored comma-separated; also reads the JSON arrays that older Django writes left behind. */
    private static final Kind<List<String>> TEXT_LIST = new Kind<>() {
        public void bind(PreparedStatement statement, int index, List<String> value) throws SQLException {
            statement.setString(index, value == null ? null : String.join(",", value));
        }

        public List<String> read(ResultSet row, String column) throws SQLException {
            String text = row.getString(column);
            if (text == null || text.isBlank()) {
                return new ArrayList<>();
            }
            if (text.trim().startsWith("[")) {
                try {
                    return new ArrayList<>(List.of(JSON.readValue(text, String[].class)));
                } catch (JsonProcessingException notJson) {
                    // fall through to the comma-separated form
                }
            }
            return new ArrayList<>(List.of(text.split(",")));
        }
    };

    /**
     * One line per stored profile column. Insert, update and row mapping are all generated
     * from this list, so a new profile field needs a migration, a field on Instructor and a line here.
     * "editable" columns can be changed by the profile owner through PATCH /instructors/{id}.
     */
    private static final List<Field<?>> FIELDS = List.of(
            field("approval_status", TEXT, Instructor::getApprovalStatus, Instructor::setApprovalStatus, "pending", false),
            field("gender", TEXT, Instructor::getGender, Instructor::setGender, "", true),
            field("phone_number", TEXT, Instructor::getPhoneNumber, Instructor::setPhoneNumber, "", true),
            field("adi_number", TEXT, Instructor::getAdiNumber, Instructor::setAdiNumber, null, true),
            field("transmission", TEXT, Instructor::getTransmission, Instructor::setTransmission, null, true),
            field("years_experience", INT, Instructor::getYearsExperience, Instructor::setYearsExperience, null, true),
            field("rating", REAL, Instructor::getRating, Instructor::setRating, null, false),
            field("car_make", TEXT, Instructor::getCarMake, Instructor::setCarMake, null, true),
            field("car_model", TEXT, Instructor::getCarModel, Instructor::setCarModel, null, true),
            field("locations", TEXT_LIST, Instructor::getLocations, Instructor::setLocations, null, true),
            field("county", TEXT, Instructor::getCounty, Instructor::setCounty, "Dublin", true),
            field("areas_covered", TEXT, Instructor::getAreasCovered, Instructor::setAreasCovered, "", true),
            field("latitude", REAL, Instructor::getLatitude, Instructor::setLatitude, null, true),
            field("longitude", REAL, Instructor::getLongitude, Instructor::setLongitude, null, true),
            field("profile_picture", TEXT, Instructor::getProfilePicture, Instructor::setProfilePicture, null, false),
            field("description", TEXT, Instructor::getDescription, Instructor::setDescription, null, true),
            field("reviews_count", INT, Instructor::getReviewsCount, Instructor::setReviewsCount, 0, false),
            field("agree_terms", FLAG, Instructor::getAgreeTerms, Instructor::setAgreeTerms, false, false),
            field("is_available", FLAG, Instructor::getAvailable, Instructor::setAvailable, true, false),
            field("is_archived", FLAG, Instructor::getArchived, Instructor::setArchived, false, false),
            field("offers_test_car_hire", FLAG, Instructor::getOffersTestCarHire, Instructor::setOffersTestCarHire, false, true),
            field("test_car_hire_price", MONEY, Instructor::getTestCarHirePrice, Instructor::setTestCarHirePrice, null, true),
            field("has_adapted_vehicle", FLAG, Instructor::getHasAdaptedVehicle, Instructor::setHasAdaptedVehicle, false, true),
            field("adapted_vehicle_types", TEXT, Instructor::getAdaptedVehicleTypes, Instructor::setAdaptedVehicleTypes, "", true),
            field("disability_experience", TEXT, Instructor::getDisabilityExperience, Instructor::setDisabilityExperience, "", true),
            field("disability_training", FLAG, Instructor::getDisabilityTraining, Instructor::setDisabilityTraining, false, true),
            field("created_at", TIME, Instructor::getCreatedAt, Instructor::setCreatedAt, null, false),
            field("updated_at", TIME, Instructor::getUpdatedAt, Instructor::setUpdatedAt, null, false));

    // Name and email belong to the user account; they are joined in, never stored on the profile.
    private static final String SELECT = "SELECT i.*, COALESCE(u.first_name, '') AS account_first_name, "
            + "COALESCE(u.last_name, '') AS account_last_name, COALESCE(u.email, '') AS account_email "
            + "FROM accounts_instructor i LEFT JOIN accounts_user u ON u.id = i.user_id";

    private static final String PAYOUT_SELECT = "SELECT i.id, i.user_id, COALESCE(u.email, '') AS email, "
            + "i.stripe_account_id, i.stripe_details_submitted, i.stripe_charges_enabled, i.stripe_payouts_enabled "
            + "FROM accounts_instructor i LEFT JOIN accounts_user u ON u.id = i.user_id";

    private static final ObjectMapper JSON = new ObjectMapper();

    private final String dbUrl;

    public InstructorRepositoryHandler(@Value("${app.database.url}") String dbUrl) {
        this.dbUrl = dbUrl;
    }

    @PostConstruct
    public void migrateSchema() {
        SchemaMigrator.migrate(dbUrl);
    }

    @Override
    public List<Instructor> getAllInstructors() {
        return query(SELECT + " ORDER BY i.id");
    }

    @Override
    public List<Instructor> getAvailableInstructors() {
        return query(SELECT + " WHERE i.is_available = 1 AND i.is_archived = 0 ORDER BY i.id");
    }

    @Override
    public List<Instructor> getPendingInstructors() {
        return query(SELECT + " WHERE i.approval_status = 'pending' AND i.is_archived = 0 ORDER BY i.id");
    }

    @Override
    public Instructor getInstructorById(Long instructorId) {
        return query(SELECT + " WHERE i.id = ?", instructorId).stream().findFirst().orElse(null);
    }

    @Override
    public Instructor getInstructorByUserId(Long userId) {
        return query(SELECT + " WHERE i.user_id = ?", userId).stream().findFirst().orElse(null);
    }

    @Override
    public Long createInstructor(Instructor instructor) {
        if (instructor.getUserId() == null) {
            throw new IllegalArgumentException("userId is required for an instructor profile");
        }
        Timestamp now = new Timestamp(System.currentTimeMillis());
        if (instructor.getCreatedAt() == null) {
            instructor.setCreatedAt(now);
        }
        if (instructor.getUpdatedAt() == null) {
            instructor.setUpdatedAt(now);
        }
        String columns = FIELDS.stream().map(Field::column).collect(Collectors.joining(", "));
        String sql = "INSERT INTO accounts_instructor (user_id, " + columns + ") VALUES (?"
                + ", ?".repeat(FIELDS.size()) + ")";
        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement(sql, PreparedStatement.RETURN_GENERATED_KEYS)) {
            statement.setLong(1, instructor.getUserId());
            int index = 2;
            for (Field<?> field : FIELDS) {
                field.bind(statement, index++, instructor, true);
            }
            statement.executeUpdate();
            try (ResultSet keys = statement.getGeneratedKeys()) {
                if (!keys.next()) {
                    throw new SQLException("Instructor insert did not return an identity");
                }
                instructor.setInstructorId(keys.getLong(1));
                return instructor.getInstructorId();
            }
        } catch (SQLiteException error) {
            if (error.getResultCode() == SQLiteErrorCode.SQLITE_CONSTRAINT_UNIQUE) {
                throw new ConflictException("An instructor profile already exists for this user");
            }
            throw new IllegalStateException("Instructor profile could not be created", error);
        } catch (SQLException error) {
            throw new IllegalStateException("Instructor profile could not be created", error);
        }
    }

    @Override
    public Instructor updateProfile(Long instructorId, Instructor changes) {
        Instructor merged = getInstructorById(instructorId);
        if (merged == null) {
            return null;
        }
        List<Field<?>> editable = FIELDS.stream().filter(Field::editable).toList();
        editable.forEach(field -> field.merge(merged, changes));
        String assignments = editable.stream().map(field -> field.column() + " = ?").collect(Collectors.joining(", "));
        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement(
                     "UPDATE accounts_instructor SET " + assignments + ", updated_at = ? WHERE id = ?")) {
            int index = 1;
            for (Field<?> field : editable) {
                field.bind(statement, index++, merged, false);
            }
            statement.setTimestamp(index++, new Timestamp(System.currentTimeMillis()));
            statement.setLong(index, instructorId);
            statement.executeUpdate();
        } catch (SQLException error) {
            throw new IllegalStateException("Instructor profile could not be updated", error);
        }
        return getInstructorById(instructorId);
    }

    @Override
    public Instructor updateApprovalStatus(Long instructorId, String approvalStatus) {
        return set(instructorId, "approval_status", approvalStatus);
    }

    @Override
    public Instructor updateAvailability(Long instructorId, boolean available) {
        return set(instructorId, "is_available", available ? 1 : 0);
    }

    @Override
    public Instructor updateProfilePicture(Long instructorId, String profilePicture) {
        return set(instructorId, "profile_picture", profilePicture);
    }

    @Override
    public PayoutAccount getPayoutAccount(long instructorId) {
        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement(PAYOUT_SELECT + " WHERE i.id = ?")) {
            statement.setLong(1, instructorId);
            try (ResultSet row = statement.executeQuery()) {
                if (!row.next()) {
                    return null;
                }
                return new PayoutAccount(row.getLong("id"), row.getLong("user_id"), row.getString("email"),
                        row.getString("stripe_account_id"), row.getInt("stripe_details_submitted") == 1,
                        row.getInt("stripe_charges_enabled") == 1, row.getInt("stripe_payouts_enabled") == 1);
            }
        } catch (SQLException error) {
            throw new IllegalStateException("Payout account lookup failed", error);
        }
    }

    @Override
    public PayoutAccount updatePayoutAccount(long instructorId, PayoutAccount changes) {
        updatePayout("id = ?", instructorId, changes, true);
        return getPayoutAccount(instructorId);
    }

    @Override
    public int updatePayoutStatusByStripeAccount(String stripeAccountId, PayoutAccount changes) {
        return updatePayout("stripe_account_id = ?", stripeAccountId, changes, false);
    }

    private int updatePayout(String filter, Object key, PayoutAccount changes, boolean allowAccountChange) {
        String sql = "UPDATE accounts_instructor SET stripe_account_id = COALESCE(?, stripe_account_id), "
                + "stripe_details_submitted = COALESCE(?, stripe_details_submitted), "
                + "stripe_charges_enabled = COALESCE(?, stripe_charges_enabled), "
                + "stripe_payouts_enabled = COALESCE(?, stripe_payouts_enabled), updated_at = ? WHERE " + filter;
        try (Connection connection = connect(); PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, allowAccountChange ? changes.stripeAccountId() : null);
            FLAG.bind(statement, 2, changes.detailsSubmitted());
            FLAG.bind(statement, 3, changes.chargesEnabled());
            FLAG.bind(statement, 4, changes.payoutsEnabled());
            statement.setTimestamp(5, new Timestamp(System.currentTimeMillis()));
            statement.setObject(6, key);
            return statement.executeUpdate();
        } catch (SQLException error) {
            throw new IllegalStateException("Payout account could not be updated", error);
        }
    }

    private Instructor set(Long instructorId, String column, Object value) {
        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement(
                     "UPDATE accounts_instructor SET " + column + " = ?, updated_at = ? WHERE id = ?")) {
            statement.setObject(1, value);
            statement.setTimestamp(2, new Timestamp(System.currentTimeMillis()));
            statement.setLong(3, instructorId);
            return statement.executeUpdate() > 0 ? getInstructorById(instructorId) : null;
        } catch (SQLException error) {
            throw new IllegalStateException("Instructor profile could not be updated", error);
        }
    }

    private List<Instructor> query(String sql, Object... parameters) {
        List<Instructor> instructors = new ArrayList<>();
        try (Connection connection = connect(); PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < parameters.length; i++) {
                statement.setObject(i + 1, parameters[i]);
            }
            try (ResultSet row = statement.executeQuery()) {
                while (row.next()) {
                    Instructor instructor = new Instructor();
                    instructor.setInstructorId(row.getLong("id"));
                    instructor.setUserId(row.getLong("user_id"));
                    instructor.setFirstName(row.getString("account_first_name"));
                    instructor.setLastName(row.getString("account_last_name"));
                    instructor.setEmail(row.getString("account_email"));
                    for (Field<?> field : FIELDS) {
                        field.load(instructor, row);
                    }
                    instructors.add(instructor);
                }
            }
        } catch (SQLException error) {
            throw new IllegalStateException("Instructor lookup failed", error);
        }
        return instructors;
    }

    private Connection connect() throws SQLException {
        Connection connection = DriverManager.getConnection(dbUrl);
        try (var statement = connection.createStatement()) {
            statement.execute("PRAGMA busy_timeout = 10000");
        } catch (SQLException error) {
            connection.close();
            throw error;
        }
        return connection;
    }
}
