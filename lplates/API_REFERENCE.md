# lplates REST API — Client Integration Reference

**Base URL:** `http://localhost:8080`  
**Auth:** JWT Bearer token (HS256)  
**Content-Type:** `application/json`

---

## Authentication

All endpoints except `/auth/**` and `/swagger-ui/**` require the header:
```
Authorization: Bearer <token>
```

### Browser clients (CORS)

Browsers on the origins in `app.cors.allowed-origin-patterns` (`LPLATES_CORS_ORIGINS`) may call
the API with `Authorization`, `Content-Type` and `Accept` headers. The default is `localhost`
and `127.0.0.1` on any port, which covers the Expo web preview. Other origins receive **403**.
`/internal/**` is never available to browsers. Phone apps and server-side clients send no
`Origin` header and are unaffected.

---

## 1. Auth Endpoints (public)

### POST /auth/register
Create a new user account. Returns a JWT on success.

**Request body:**
```json
{
  "username":  "john_doe",
  "firstName": "John",
  "lastName":  "Doe",
  "email":     "john@example.ie",
  "password":  "secret123",
  "role":      "LEARNER"
}
```
`role` must be one of: `LEARNER`, `INSTRUCTOR`, `ADMIN`. Defaults to `LEARNER` if omitted.

**201 Response:**
```json
{
  "token":    "eyJhbGciOiJIUzI1NiJ9...",
  "type":     "Bearer",
  "userId":   5,
  "username": "john_doe",
  "role":     "LEARNER"
}
```

**409 Conflict** — username or email already in use.

---

### POST /auth/login
Exchange credentials for a JWT.

**Request body:**
```json
{
  "username": "john_doe",
  "password": "secret123"
}
```

**200 Response:** same shape as `/auth/register`.

**401** — invalid credentials.

**Default admin account (seeded on first startup):**
- username: `admin`
- password: `admin123`

---

## 2. User Endpoints

### GET /users/me
Returns the currently authenticated user's basic info.

**200 Response:**
```json
{
  "id":        5,
  "username":  "john_doe",
  "firstName": "John",
  "lastName":  "Doe",
  "email":     "john@example.ie",
  "role":      "LEARNER",
  "active":    true,
  "createdAt": "2026-07-19T10:00:00.000+00:00"
}
```
Note: `password` is never returned.

---

### GET /users/me/profile
Returns a role-specific profile. Shape varies by role (see below).

#### LEARNER profile response:
```json
{
  "user": { "id": 5, "username": "john_doe", "role": "LEARNER", ... },
  "bookings": [
    {
      "lessonId":     1,
      "instructorId": 2,
      "studentId":    5,
      "scheduledDate": "2026-08-01",
      "scheduledTime": "09:00:00",
      "durationMinutes": 60,
      "status":       "confirmed",
      "paymentStatus": "paid",
      "price":        60.00,
      "currency":     "EUR",
      "lessonType":   "lesson",
      "edtModule":    "",
      "edtCompleted": false,
      "notes":        ""
    }
  ],
  "edtProgress": [
    {
      "id":           1,
      "studentId":    5,
      "moduleNumber": 1,
      "moduleName":   "Car Familiarisation",
      "completed":    true,
      "lessonId":     7,
      "completedAt":  "2026-06-01T09:00:00.000+00:00"
    }
  ],
  "edtSummary": {
    "totalModules":     12,
    "completedModules": 6,
    "remainingModules": 6,
    "fullyCompleted":   false
  }
}
```

#### INSTRUCTOR profile response:
```json
{
  "user": { "id": 3, "username": "sean_m", "role": "INSTRUCTOR", ... },
  "instructor": {
    "instructorId":      1,
    "userId":            3,
    "firstName":         "Sean",
    "lastName":          "Murphy",
    "email":             "sean@lplates.ie",
    "approvalStatus":    "approved",
    "gender":            "male",
    "transmission":      "manual",
    "rating":            4.8,
    "carMake":           "Toyota",
    "carModel":          "Corolla",
    "locations":         ["Drumcondra", "Glasnevin"],
    "yearsExperience":   8,
    "reviewsCount":      42,
    "available":         true,
    "offersTestCarHire": false,
    "testCarHirePrice":  null,
    "lessons": [ ... ]
  }
}
```

#### ADMIN response:
Plain `User` object (same as `/users/me`).

---

### GET /users/{id}  *(ADMIN only)*
Returns basic user info for any user by ID.

### DELETE /users/{id}  *(ADMIN only)*
Archives the account by setting `active=false` and archives the user's instructor
profile. Existing JWTs and future logins are rejected.
Rates, lessons, payment/Stripe fields, feedback and EDT history are retained.
Returns **204 No Content**, or **404** if missing/already inactive. Archiving the
current administrator's own account returns **409**. This endpoint no longer
physically deletes user rows.

### GET /users/  *(ADMIN only)*
Returns all users as an array.

### GET /users/{id}/profile  *(ADMIN only)*
Returns role-specific profile for any user.

---

## 3. Instructor Endpoints

An instructor's `firstName`, `lastName` and `email` are **read from the owning user account**
(`accounts_user`) every time. They are not stored on the profile and are ignored in requests.

### GET /instructors/public  *(no sign-in needed)*
Approved, available, non-archived instructors with public fields only: `instructorId`,
`firstName`, `lastName`, `transmission`, `yearsExperience`, `rating`, `reviewsCount`, `carMake`,
`carModel`, `locations`, `county`, `areasCovered`, `latitude`, `longitude`, `profilePicture`,
`description`, `offersTestCarHire`, `hasAdaptedVehicle`. Optional `?county=Dublin` filter.
Email, phone, ADI number and user ID are never included.

### GET /instructors/  *(authenticated)*
Returns instructors currently accepting bookings (`available: true`).

### GET /instructors/all  *(ADMIN only)*
Every profile, including pending, unavailable and archived ones.

### GET /instructors/me  *(authenticated)*
The caller's own profile in any approval state. **404** if they have none.

### GET /instructors/{instructorId}  *(authenticated)*
Returns a single instructor by their instructor ID (not user ID).

### POST /instructors/create  *(authenticated)*
Creates the caller's instructor profile and returns it with **201**. One profile per user
(**409** otherwise). A `LEARNER` who applies becomes an `INSTRUCTOR` account. For an `ADMIN`
token, `userId` is required and names the account that will own the profile.

For non-admin callers the API sets `approvalStatus` to `pending` and ignores `rating`,
`reviewsCount`, `archived` and `profilePicture`; upload the photo separately.

**Request body (all optional):**
```json
{
  "adiNumber":         "ADI-001",
  "gender":            "male",
  "phoneNumber":       "0851234567",
  "transmission":      "manual",
  "yearsExperience":   8,
  "carMake":           "Toyota",
  "carModel":          "Corolla",
  "locations":         ["Drumcondra", "Glasnevin"],
  "county":            "Dublin",
  "areasCovered":      "Drumcondra, Glasnevin",
  "latitude":          53.3698,
  "longitude":         -6.2603,
  "description":       "Experienced instructor",
  "agreeTerms":        true,
  "offersTestCarHire": false,
  "testCarHirePrice":  null
}
```

### PATCH /instructors/{instructorId}  *(owning INSTRUCTOR or ADMIN)*
Updates the owner-editable fields: `gender`, `phoneNumber`, `adiNumber`, `transmission`,
`yearsExperience`, `carMake`, `carModel`, `locations`, `county`, `areasCovered`, `latitude`,
`longitude`, `description`, `offersTestCarHire`, `testCarHirePrice`, `hasAdaptedVehicle`,
`adaptedVehicleTypes`, `disabilityExperience`, `disabilityTraining`.
Omitted or `null` fields are left unchanged; every other field in the body is ignored.

**200** the updated `Instructor`. **422** invalid value (for example an unknown `transmission`, a
negative price, or `offersTestCarHire: true` with no price). **403** not the owner. **404** missing
or archived profile.

### GET /instructors/{instructorId}/lessons
Returns the instructor object with their full lesson list embedded.

### GET /instructors/pending  *(ADMIN only)*
Returns all instructors with `approvalStatus` = `pending`.

### PATCH /instructors/{instructorId}/approval  *(ADMIN only)*
Approve or reject an instructor sign-up.

**Request body:**
```json
{ "approvalStatus": "approved" }
```
`approvalStatus` must be one of: `pending`, `approved`, `rejected`.

**200 Response:** the updated `Instructor` object.
**404** — instructor not found. **400** — invalid `approvalStatus`.

### PATCH /instructors/{instructorId}/availability  *(owning INSTRUCTOR or ADMIN)*
Quickly toggle whether the instructor is accepting bookings. Designed for a UI switch; defaults to `true`.

**Request body:**
```json
{ "available": false }
```

**200 Response:** the updated `Instructor` object.
**400** — missing `available`. **403** — not the owning instructor and not an ADMIN. **404** — instructor not found.

### POST /instructors/{instructorId}/profile-picture  *(owning INSTRUCTOR or ADMIN)*
Uploads a profile picture. Stored files are public: `GET /uploads/**` needs no token. `multipart/form-data` with a `file` part (JPEG/PNG/WEBP, max 5MB).

**200 Response:** the updated `Instructor` object, with `profilePicture` set to a URL such as
`/uploads/instructors/{instructorId}/<generated-name>.jpg`, servable directly from the API's base URL.

**403** — not the owning instructor and not an ADMIN. **415** — unsupported file type.

---

## 4. Lesson Endpoints  *(authenticated)*

### GET /lessons/
All lessons (ADMIN only). Returns **200** with an array, including `[]`.

### GET /lessons/{lessonId}
Single lesson, participant or ADMIN only. All authorized booking responses (including profile
and instructor lesson lists) retain existing fields and add these read-only contacts:
```json
{
  "student": {"id": 5, "firstName": "Casey", "lastName": "Learner", "email": "casey@example.test"},
  "instructorName": "Pat Teacher",
  "instructorEmail": "pat@example.test",
  "instructorPhone": "+3531234567"
}
```
Contacts resolve `studentId` against canonical `accounts_user.id` and `instructorId` against
the API instructor repository, including archived/inactive records. Missing referenced API identities fail with
**404**; storage failures fail with **500**, not empty lists/not-found. Contacts are not public.

### GET /lessons/me
Returns **200** with an array (`[]` when empty) of the authenticated API user's learner lessons
plus lessons belonging to their API instructor profile, deduplicated by `lessonId`. ADMIN sees
all lessons. Archived instructor profiles still supply historical lessons.

### POST /lessons/create  *(LEARNER, INSTRUCTOR, ADMIN)*
Book a new lesson. The API sets `studentId` to the authenticated user's canonical API `id`
and derives price, currency, pending/unpaid state, timestamps, cancellation and EDT completion flags.
Client-supplied values for these trusted fields cannot override them. Returns **201** with a Booking.
Instructor accounts may request lessons as themselves in learner mode, including with another
approved/available instructor. They cannot book on behalf of another user or gain assigned-instructor
authority over their learner bookings. `/lessons/me` unions their learner and teaching lessons.

**Request body:**
```json
{
  "instructorId":    2,
  "scheduledDate":   "2026-08-10",
  "scheduledTime":   "09:00:00",
  "durationMinutes": 60,
  "lessonType":      "lesson",
  "edtModule":       "",
  "notes":           ""
}
```
`lessonType` values: `lesson`, `edt`, `test_car_hire`. Use `test_car_hire` for bookings where the
learner just hires the instructor's car (e.g. for a test), not a taught lesson. Only instructors with
`offersTestCarHire: true` can be booked this way; the API derives price from `testCarHirePrice`.
An instructor must be approved, available and not archived, and the lesson must be in the future.
All server-resolved prices, including legacy test-car-hire profile rates, must be nonnegative.
Negative/missing stored rates are rejected (**409**) before creating a booking; zero-priced rates
remain valid. Clients need not send price, currency or lifecycle/payment state.
Overlapping pending/confirmed reservations return **409**, including under concurrent writes.

### PUT /lessons/update/{lessonId}
Assigned instructor or ADMIN only. Compatibility endpoint for **notes-only** updates:
`{"notes":"Updated lesson note"}`. Other existing fields may be echoed unchanged, but attempts to
change schedule, status, identities, duration/type, price/payment, cancellation or EDT state return
**409**. Terminal lessons cannot be updated/resurrected. Use dedicated lifecycle endpoints.

### POST /lessons/confirm/{lessonId}
Assigned instructor or ADMIN only. Atomically requires `pending`, sets status to `confirmed`,
and changes payment `unpaid` to `awaiting`; all other payment states are preserved.
Repeated/non-pending confirmations return **409**.

### POST /lessons/{lessonId}/reschedule
Learner owner or ADMIN only. Narrow request body:
```json
{"scheduledDate":"2026-11-10","scheduledTime":"09:00:00","reason":"Travel plans changed"}
```
`scheduledDate` and `scheduledTime` are required ISO values; `reason` is optional.
Only pending/confirmed lessons may move, to a future non-overlapping time. Participant IDs,
duration/type, price/currency, payment and EDT state remain unchanged. A nonblank reason is appended
to notes as `Reschedule reason: ...`; omitted/blank reasons leave notes unchanged.
Returns **200** with the updated Booking; invalid dates/required values **422**, malformed JSON
**400**, unauthorized **403**, state/overlap/stale-write conflicts **409**.

### POST /lessons/{lessonId}/cancel
Participant or ADMIN only. Optional body `{"reason":"Plans changed"}`. Only pending/confirmed
lessons may cancel. A paid lesson returns **409** until its refund is initiated; `refund_pending`
and `refunded` may cancel, without changing payment/Stripe fields. Returns **200** with the updated
Booking in `cancelled` state and the supplied cancellation reason (or empty string).

### POST /lessons/{lessonId}/decline
Assigned instructor or ADMIN only. Optional body `{"reason":"Not available"}`. Pending lessons
only; uses `cancelled` state for the existing web UX and the same paid/refund safety as cancellation.
Returns **200** with the updated Booking.

### POST /lessons/{lessonId}/complete  *(INSTRUCTOR, ADMIN)*
Atomically requires `confirmed` and marks the lesson completed; repeated completion returns **409**.
The EDT module and note are nullable; omit both for a normal lesson completion. If `edtModuleNumber`
is supplied, lesson completion and EDT progress/provenance commit together or roll back together.
An already completed EDT module cannot have its provenance reassigned (**409**).

**Request body:** optional
```json
{
  "edtModuleNumber": 3,
  "edtNote": "Covered changing direction, reverse around corner, and junction observation."
}
```

**Response body:**
```json
{
  "lesson": { ... },
  "edtProgress": {
    "studentId": 5,
    "moduleNumber": 3,
    "completed": true,
    "lessonId": 12,
    "completedAt": "2026-08-29T18:30:00.000+00:00",
    "note": "Covered changing direction, reverse around corner, and junction observation.",
    "loggedByInstructorId": 2,
    "loggedAt": "2026-08-29T18:30:00.000+00:00"
  }
}
```

For non-EDT completions, `edtProgress` is `null`.

### GET /lessons/pending
All lessons with status `pending` (ADMIN only). **200** array, including `[]`.

### GET /lessons/instructor/{instructorId}
All lessons for the owning API instructor or ADMIN, including archived history. **200** array, including `[]`.

### GET /lessons/student/{studentId}
All lessons for the learner owner or ADMIN (use the authenticated user's canonical API `id`).
**200** array, including `[]`.

Booking repository mutations reserve SQLite's writer lock before validation and writes, reject stale
snapshots/state changes, and explicitly roll back on SQL or validation failure. No SQL/schema failure
is treated as successful mutation, missing record or an empty booking list.

---

## 5. EDT Progress Endpoints  *(LEARNER, ADMIN)*

Ireland's EDT consists of 12 mandatory modules. One record per student/module pair.

### GET /edt/student/{studentId}
All 12 module records for a student, ordered by `moduleNumber`.

### GET /edt/student/{studentId}/module/{moduleNumber}
Single module record. `moduleNumber` 1–12.

### POST /edt/create
Create or upsert an EDT progress record.

**Request body:**
```json
{
  "studentId":    5,
  "moduleNumber": 1,
  "moduleName":   "Car Familiarisation",
  "completed":    false,
  "lessonId":     null,
  "completedAt":  null,
  "note":         null,
  "loggedByInstructorId": null,
  "loggedAt":     null
}
```

### PUT /edt/complete/{studentId}/{moduleNumber}/{lessonId}
Mark a module as completed and link it to the lesson that completed it.

### GET /edt/
All EDT progress records (all students).

### GET /edt/{id}
Single record by ID.

**EDT module names (1–12):**

| # | Module name               |
|---|---------------------------|
| 1 | Car Familiarisation       |
| 2 | Correct Position          |
| 3 | Basic Manoeuvres          |
| 4 | Changing Direction        |
| 5 | Moving Off and Stopping   |
| 6 | Awareness and Anticipation|
| 7 | Reaction Time             |
| 8 | Overtaking                |
| 9 | Speed Management          |
|10 | Night Driving             |
|11 | Motorway Driving          |
|12 | Eco Driving               |

---

## 6. Pricing Endpoints

### POST /pricing/create
```json
{
  "instructorId":    2,
  "durationMinutes": 60,
  "price":           60.00
}
```

### GET /pricing/{pricingId}
Owner/admin-only read.

### GET /pricing/instructor/{instructorId}
Any authenticated role may read an existing non-archived instructor's rates.
Returns **200** with an array (including `[]`), or **404** for a missing/archived
instructor. Records contain `id`, `instructorId`, `durationMinutes` and `price`.

### DELETE /pricing/{pricingId}
Owner/admin-only mutation. Creation also requires INSTRUCTOR/ADMIN; non-admin
requests use the authenticated instructor identity. Supported durations are
30, 45, 60, 90 and 120 minutes. Duplicate duration creation returns **409**
without overwriting the rate. Database failures are errors, not successful or
empty responses.

### DELETE /instructors/{instructorId}
Owner/admin-only profile archival. Sets `archived=true` and `available=false`
while preserving rates and all lesson/payment/feedback/EDT history. The account
remains active. Missing/already archived profiles return **404**; success is
**204**. No automatic Stripe account closure, refund, or restore workflow is
provided.

The web client archives users and profiles through these endpoints; it has no
tables of its own for them.

---

## 7. Feedback Endpoints  *(authenticated)*

### POST /feedback/create
```json
{
  "lessonId":  1,
  "authorId":  5,
  "rating":    5,
  "comment":   "Great lesson!"
}
```
`rating` is 1–5. One feedback per completed lesson (unique constraint). The API derives author
and creation timestamp; repeated create returns **409**. Feedback responses include `feedbackId`,
`lessonId`, `authorId`, `rating`, `comment`, `createdAt`; the existing `id` alias is retained.

### PUT /feedback/{feedbackId}
Edit an existing submitted review as its learner owner or ADMIN. Narrow body:
```json
{"rating": 4, "comment": "Updated review"}
```
Rating is required and must be 1–5 (**422** otherwise); the associated lesson must still be
completed (**409** otherwise). This is an edit, not a duplicate-create check. Lesson ID, author ID,
feedback ID and `createdAt` are immutable. Returns **200** with the updated feedback.
Nonowners/assigned instructors receive **403**; missing feedback receives **404**.
Insert/edit transactions and touched reads fail explicitly with **500** on storage/schema errors,
never **200 null** or a misleading no-review response.

### GET /feedback/{feedbackId}
Learner author or ADMIN only.
### GET /feedback/lesson/{lessonId}
Lesson participant or ADMIN only. **404 means no submitted review** when the lesson exists and is
authorized; storage failures are **500**.
### GET /feedback/instructor/{instructorId}

---

## 8. Internal Payment Endpoints  *(service token only)*

The web client talks to Stripe and stores what it learns here. These endpoints accept only the
`X-Service-Token` header, whose value must equal the API's `app.service.token`
(`LPLATES_SERVICE_TOKEN`, at least 32 characters). User JWTs, including ADMIN, receive **403**;
a missing or wrong token receives **401**. With no token configured they are unreachable.
The token is not accepted anywhere else.

### GET /internal/payments/lessons/{lessonId}
`lessonId`, `studentId`, `instructorId`, `status`, `scheduledDate`, `scheduledTime`,
`durationMinutes`, `price`, `currency`, `paymentStatus`, `stripeCheckoutSessionId`,
`stripePaymentIntentId`, `stripeChargeId`, `stripeRefundId`, `platformFeeAmount`,
`instructorPayoutAmount`. **404** if the lesson does not exist.

### PATCH /internal/payments/lessons/{lessonId}
Updates only the supplied payment fields: `paymentStatus` (`unpaid`, `awaiting`, `paid`,
`refund_pending`, `refunded`), the four Stripe references and the two amounts. Booking fields in
the body are ignored. **422** for an unknown status or a negative amount.

### GET /internal/payments/instructors/{instructorId}
`instructorId`, `userId`, `email`, `stripeAccountId`, `detailsSubmitted`, `chargesEnabled`,
`payoutsEnabled`.

### PATCH /internal/payments/instructors/{instructorId}
Updates the supplied fields of the instructor's Stripe Connect state.

### PATCH /internal/payments/stripe-accounts/{stripeAccountId}
For Stripe `account.updated` events. Updates the three flags of the instructor holding that
Stripe account and returns `{"updated": 0 | 1}`. It cannot change the account ID.

Lesson and instructor responses for users never contain Stripe references.

---

## Database

The API is the only program that opens its database, and it owns the whole schema.

| Table                      | Key columns                                            |
|----------------------------|--------------------------------------------------------|
| `accounts_user`            | `id`, `username`, `first_name`, `last_name`, `email`, `role` |
| `accounts_instructor`      | `id`, `user_id` (unique) → `accounts_user.id`; no name or email columns |
| `bookings_lesson`          | `id`, `instructor_id` → `accounts_instructor.id`, `student_id` → `accounts_user.id` |
| `bookings_instructorpricing`| `id`, `instructor_id` → `accounts_instructor.id`      |
| `bookings_feedback`        | `id`, `lesson_id` (unique), `author_id`               |
| `bookings_edtprogress`     | `id`, `student_id`, `module_number` (unique pair), `lesson_id`, `note`, `logged_by_instructor_id`, `logged_at` |

### Changing the schema

Schema changes are Flyway migrations and run automatically at startup. Never alter the database
by hand or from another program.

To add an instructor profile field:

1. Add `src/main/resources/db/migration/V3__describe_the_change.sql` (use the next free number), for
   example `ALTER TABLE accounts_instructor ADD COLUMN languages TEXT NOT NULL DEFAULT '';`
2. Add the field to `Instructor.java`.
3. Add one line to the `FIELDS` list in `InstructorRepositoryHandler.java`.

Insert, update and reading all follow from that list. Never edit a migration that has already
run; add a new one.

### Starting again with fresh mock data

```powershell
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.arguments=--mockdata.reset=true"
```

This writes a backup copy next to the database (`*.before-reset-<timestamp>.db`), drops the API's
tables, rebuilds them from the migrations and reseeds. Use it for one start only.

---

## Role Permission Summary

| Endpoint group   | LEARNER | INSTRUCTOR | ADMIN |
|------------------|---------|------------|-------|
| `/auth/**`       | public  | public     | public|
| `/instructors/public`, `/uploads/**` | public | public | public |
| `/instructors/**`| read+apply | read+own profile, photo, availability | full  |
| `/instructors/all` | — | — | full |
| `/internal/**`   | —       | —          | — (service token only) |
| `/instructors/pending`, `/instructors/*/approval` | — | — | full |
| `/lessons/**`    | own read+create+reschedule+cancel | own read+self create/learner actions; assigned confirm+decline+complete+notes | full |
| `/edt/**`        | read own progress | assigned completion | full  |
| `/pricing/instructor/*` | read | read | read |
| `/pricing/**`    | —       | own records | full |
| `/feedback/**`   | full    | read       | full  |
| `/users/me`      | self    | self       | self  |
| `/users/**`      | self    | self       | full  |

---

## Web Client Notes

1. Send `Authorization: Bearer <token>` from `/auth/login` on every request.
2. `studentId` on lessons is the learner's `accounts_user.id`; `instructorId` is the profile ID
   from `/instructors/me`, not a user ID.
3. Show names and contact details from API responses. The web client keeps no copy of them.
4. New profiles are `pending` until an ADMIN calls `PATCH /instructors/{id}/approval`.
5. Payment state goes through `/internal/payments/**` with the service token, never through the
   database.
