"""
models.py — the shape of every table in the database.

Design rules that make offline sync on the phone possible:

  * Every ID is a UUID (a random 36-character string).  The phone can make up
    IDs while offline and they will never collide with IDs from the server.
  * Every synced record has created_at / updated_at timestamps.
      - updated_at is "when the user last changed it" (used to decide which
        copy wins when the phone and the server both changed the same record:
        the newest edit wins).
      - server_modified_at is "when the SERVER last stored it" (used by the
        sync endpoint to answer "what changed since my last sync?").
  * Deleting only sets deleted_at ("soft delete").  The row stays so the
    deletion itself can be sent to the phone.
  * Every record carries owner_id so one user can never see another's data.
"""

from __future__ import annotations

import uuid
from datetime import UTC, date, datetime

from sqlalchemy import (
    Boolean,
    Date,
    DateTime,
    ForeignKey,
    Index,
    Integer,
    String,
    Text,
    TypeDecorator,
)
from sqlalchemy.orm import Mapped, mapped_column

from .database import Base


def utcnow() -> datetime:
    """Current time in UTC (time zones are converted only for display)."""
    return datetime.now(UTC)


def new_id() -> str:
    """A new random UUID, as text."""
    return str(uuid.uuid4())


class UTCDateTime(TypeDecorator):
    """A timestamp column that is ALWAYS UTC.

    SQLite has no time-zone support, so we store plain UTC values and attach
    the UTC label again when reading.  This avoids subtle "off by N hours"
    bugs when comparing phone and server timestamps."""

    impl = DateTime
    cache_ok = True

    def process_bind_param(self, value, dialect):
        if value is None:
            return None
        if value.tzinfo is None:
            value = value.replace(tzinfo=UTC)
        return value.astimezone(UTC).replace(tzinfo=None)

    def process_result_value(self, value, dialect):
        if value is None:
            return None
        return value.replace(tzinfo=UTC)


# ---------------------------------------------------------------------------
# Accounts & logins
# ---------------------------------------------------------------------------
class User(Base):
    """A person who can log in.  Passwords are stored only as Argon2 hashes."""

    __tablename__ = "users"

    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=new_id)
    username: Mapped[str] = mapped_column(String(64), unique=True, index=True)
    password_hash: Mapped[str] = mapped_column(String(255))
    is_admin: Mapped[bool] = mapped_column(Boolean, default=False)
    failed_logins: Mapped[int] = mapped_column(Integer, default=0)
    locked_until: Mapped[datetime | None] = mapped_column(UTCDateTime, nullable=True)
    created_at: Mapped[datetime] = mapped_column(UTCDateTime, default=utcnow)
    updated_at: Mapped[datetime] = mapped_column(UTCDateTime, default=utcnow)


class AuthToken(Base):
    """A login session.  We store only a SHA-256 *hash* of the token, so even
    someone who steals the database file cannot reuse active logins."""

    __tablename__ = "auth_tokens"

    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=new_id)
    user_id: Mapped[str] = mapped_column(ForeignKey("users.id", ondelete="CASCADE"), index=True)
    token_hash: Mapped[str] = mapped_column(String(64), unique=True, index=True)
    client: Mapped[str] = mapped_column(String(16), default="web")  # "web" or "android"
    created_at: Mapped[datetime] = mapped_column(UTCDateTime, default=utcnow)
    expires_at: Mapped[datetime] = mapped_column(UTCDateTime)
    last_used_at: Mapped[datetime | None] = mapped_column(UTCDateTime, nullable=True)
    revoked: Mapped[bool] = mapped_column(Boolean, default=False)
    # Settings > Connected devices (D171): what the device says it is, a name the person can change, and where it last called from.
    device_name: Mapped[str] = mapped_column(String(64), default="")
    device_model: Mapped[str] = mapped_column(String(96), default="")
    device_os: Mapped[str] = mapped_column(String(48), default="")
    app_version: Mapped[str] = mapped_column(String(24), default="")
    last_ip: Mapped[str] = mapped_column(String(64), default="")


class PairingCode(Base):
    """A one-time code shown as a QR code to connect a phone without typing
    the address, username or password.  Only a SHA-256 hash is stored; the
    code works once and expires after a few minutes."""

    __tablename__ = "pairing_codes"

    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=new_id)
    user_id: Mapped[str] = mapped_column(ForeignKey("users.id", ondelete="CASCADE"), index=True)
    code_hash: Mapped[str] = mapped_column(String(64), unique=True, index=True)
    created_at: Mapped[datetime] = mapped_column(UTCDateTime, default=utcnow)
    expires_at: Mapped[datetime] = mapped_column(UTCDateTime)
    used_at: Mapped[datetime | None] = mapped_column(UTCDateTime, nullable=True)


class UserSettings(Base):
    """Per-user preferences (theme, push notifications, units)."""

    __tablename__ = "user_settings"

    user_id: Mapped[str] = mapped_column(ForeignKey("users.id", ondelete="CASCADE"), primary_key=True)
    theme: Mapped[str] = mapped_column(String(8), default="system")  # light | dark | system
    distance_unit: Mapped[str] = mapped_column(String(2), default="mi")  # mi | km
    currency: Mapped[str] = mapped_column(String(3), default="USD")
    ntfy_enabled: Mapped[bool] = mapped_column(Boolean, default=False)
    ntfy_topic: Mapped[str] = mapped_column(String(64), default="")
    # The services on Add Service's Quick Log row (catalog type keys, comma separated); empty = the usual five (issue #81).
    quick_services: Mapped[str] = mapped_column(String(600), default="")
    # "Prepared by" on the complete report's cover (issue #86); empty = the line is left out.
    report_name: Mapped[str] = mapped_column(String(120), default="")
    # What a shop charges per hour, in cents (D143): Metrics multiplies your DIY hours by it.  NULL = not set.
    shop_rate_cents: Mapped[int | None] = mapped_column(Integer, nullable=True)
    updated_at: Mapped[datetime] = mapped_column(UTCDateTime, default=utcnow)
    server_modified_at: Mapped[datetime] = mapped_column(UTCDateTime, default=utcnow)


# ---------------------------------------------------------------------------
# Shared columns for every synced record
# ---------------------------------------------------------------------------
class SyncMixin:
    """Columns every synced table shares (see the module comment above)."""

    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=new_id)
    owner_id: Mapped[str] = mapped_column(ForeignKey("users.id", ondelete="CASCADE"), index=True)
    created_at: Mapped[datetime] = mapped_column(UTCDateTime, default=utcnow)
    updated_at: Mapped[datetime] = mapped_column(UTCDateTime, default=utcnow)
    deleted_at: Mapped[datetime | None] = mapped_column(UTCDateTime, nullable=True)
    server_modified_at: Mapped[datetime] = mapped_column(UTCDateTime, default=utcnow, index=True)


# ---------------------------------------------------------------------------
# Vehicles and everything that belongs to a vehicle
# ---------------------------------------------------------------------------
class Vehicle(SyncMixin, Base):
    """A car or motorcycle."""

    __tablename__ = "vehicles"

    kind: Mapped[str] = mapped_column(String(16), default="car")  # car | motorcycle
    year: Mapped[int | None] = mapped_column(Integer, nullable=True)
    make: Mapped[str] = mapped_column(String(64), default="")
    model: Mapped[str] = mapped_column(String(64), default="")
    trim: Mapped[str] = mapped_column(String(64), default="")
    nickname: Mapped[str] = mapped_column(String(64), default="")
    vin: Mapped[str] = mapped_column(String(17), default="")
    current_mileage: Mapped[int | None] = mapped_column(Integer, nullable=True)
    mileage_unit: Mapped[str] = mapped_column(String(2), default="mi")
    photo_attachment_id: Mapped[str | None] = mapped_column(String(36), nullable=True)
    parts_url: Mapped[str] = mapped_column(String(500), default="")  # optional override
    owners_url: Mapped[str] = mapped_column(String(500), default="")  # optional override
    notes: Mapped[str] = mapped_column(Text, default="")
    # How the vehicle was acquired (issue #17).  All optional; NULL / "" means "not entered", never zero.
    purchase_price_cents: Mapped[int | None] = mapped_column(Integer, nullable=True)
    purchase_date: Mapped[date | None] = mapped_column(Date, nullable=True)
    purchase_mileage: Mapped[int | None] = mapped_column(Integer, nullable=True)
    purchase_type: Mapped[str] = mapped_column(String(8), default="")  # "" | new | used | leased | gifted | other


class VehicleSpec(SyncMixin, Base):
    """One spec value, e.g. key='oil_type' value='0W-20' source='user'.

    source says where the value came from — vin, sticker, user, unverified,
    provider or carfax — and is shown as a label next to the value."""

    __tablename__ = "vehicle_specs"
    __table_args__ = (Index("ix_spec_vehicle_key", "vehicle_id", "key"),)

    vehicle_id: Mapped[str] = mapped_column(ForeignKey("vehicles.id", ondelete="CASCADE"), index=True)
    key: Mapped[str] = mapped_column(String(64))
    value: Mapped[str] = mapped_column(String(255), default="")
    source: Mapped[str] = mapped_column(String(16), default="user")


class Entry(SyncMixin, Base):
    """A maintenance OR repair record (kind tells which)."""

    __tablename__ = "entries"

    vehicle_id: Mapped[str] = mapped_column(ForeignKey("vehicles.id", ondelete="CASCADE"), index=True)
    kind: Mapped[str] = mapped_column(String(16), default="maintenance")  # maintenance | repair
    type_key: Mapped[str] = mapped_column(String(64), default="custom")
    custom_type: Mapped[str] = mapped_column(String(64), default="")  # name when type is "custom"
    date: Mapped[date] = mapped_column(Date)
    mileage: Mapped[int | None] = mapped_column(Integer, nullable=True)
    description: Mapped[str] = mapped_column(String(500), default="")
    parts_used: Mapped[str] = mapped_column(Text, default="")
    cost_cents: Mapped[int | None] = mapped_column(Integer, nullable=True)  # the TOTAL: what every screen, report and Metric uses
    # Optional breakdown of the total (issue #18, phase 5).  Empty = not itemized (never treated as zero).
    parts_cost_cents: Mapped[int | None] = mapped_column(Integer, nullable=True)
    labor_cost_cents: Mapped[int | None] = mapped_column(Integer, nullable=True)
    other_cost_cents: Mapped[int | None] = mapped_column(Integer, nullable=True)
    performed_by: Mapped[str] = mapped_column(String(8), default="diy")  # diy | shop
    shop_name: Mapped[str] = mapped_column(String(128), default="")
    notes: Mapped[str] = mapped_column(Text, default="")
    source: Mapped[str] = mapped_column(String(16), default="manual")  # manual | carfax
    # The owner looked at this record's category and chose "Keep as is" in the review panel (issue #67).  Kept with the record,
    # so every device agrees; it used to live only on the device where the button was pressed.
    kind_confirmed: Mapped[bool] = mapped_column(Boolean, default=False)
    # How long the job took, in minutes (D143): from the Service Board's timer, or typed.  NULL = not timed.
    minutes: Mapped[int | None] = mapped_column(Integer, nullable=True)


class EntryPart(SyncMixin, Base):
    """One part the owner says was installed in a history entry (issue #18, phase 6).

    It records what the PERSON entered.  It is never filled from "compatible" or "recommended" data and never created
    automatically.  `entries.parts_used` (free text) is kept as it is."""

    __tablename__ = "entry_parts"

    vehicle_id: Mapped[str] = mapped_column(ForeignKey("vehicles.id", ondelete="CASCADE"), index=True)
    entry_id: Mapped[str] = mapped_column(ForeignKey("entries.id", ondelete="CASCADE"), index=True)
    name: Mapped[str] = mapped_column(String(128), default="")
    brand: Mapped[str] = mapped_column(String(64), default="")
    part_number: Mapped[str] = mapped_column(String(64), default="")
    origin: Mapped[str] = mapped_column(String(12), default="unknown")  # oem | aftermarket | unknown
    quantity: Mapped[int] = mapped_column(Integer, default=1)
    unit_cost_cents: Mapped[int | None] = mapped_column(Integer, nullable=True)
    notes: Mapped[str] = mapped_column(Text, default="")
    part_id: Mapped[str | None] = mapped_column(String(36), nullable=True)  # link to a saved part (a hint, not enforced)


class Attachment(SyncMixin, Base):
    """An uploaded file (photo, receipt, sticker photo, manual PDF ...).

    The file itself lives in the uploads folder under a random name
    (stored_name).  The original file name is kept only for display."""

    __tablename__ = "attachments"

    vehicle_id: Mapped[str | None] = mapped_column(ForeignKey("vehicles.id", ondelete="CASCADE"), index=True, nullable=True)
    entry_id: Mapped[str | None] = mapped_column(ForeignKey("entries.id", ondelete="CASCADE"), index=True, nullable=True)
    # photo | receipt | sticker | manual | vehicle_photo | carfax
    category: Mapped[str] = mapped_column(String(16), default="photo")
    content_type: Mapped[str] = mapped_column(String(64))
    stored_name: Mapped[str] = mapped_column(String(80), default="")
    original_name: Mapped[str] = mapped_column(String(128), default="")
    caption: Mapped[str] = mapped_column(String(255), default="")
    size_bytes: Mapped[int] = mapped_column(Integer, default=0)
    sha256: Mapped[str] = mapped_column(String(64), default="")
    width: Mapped[int | None] = mapped_column(Integer, nullable=True)
    height: Mapped[int | None] = mapped_column(Integer, nullable=True)
    page_count: Mapped[int | None] = mapped_column(Integer, nullable=True)
    has_file: Mapped[bool] = mapped_column(Boolean, default=False)


class Reminder(SyncMixin, Base):
    """'Do X every N miles or M months, whichever comes first.'"""

    __tablename__ = "reminders"

    vehicle_id: Mapped[str] = mapped_column(ForeignKey("vehicles.id", ondelete="CASCADE"), index=True)
    type_key: Mapped[str] = mapped_column(String(64), default="custom")
    title: Mapped[str] = mapped_column(String(128), default="")
    interval_miles: Mapped[int | None] = mapped_column(Integer, nullable=True)
    interval_months: Mapped[int | None] = mapped_column(Integer, nullable=True)
    last_done_date: Mapped[date | None] = mapped_column(Date, nullable=True)
    last_done_mileage: Mapped[int | None] = mapped_column(Integer, nullable=True)
    enabled: Mapped[bool] = mapped_column(Boolean, default=True)
    notes: Mapped[str] = mapped_column(Text, default="")
    # Bookkeeping for push alerts so we don't spam the same alert.
    last_notified_status: Mapped[str] = mapped_column(String(16), default="")
    last_notified_at: Mapped[datetime | None] = mapped_column(UTCDateTime, nullable=True)


class OdometerReading(SyncMixin, Base):
    """One odometer reading at a point in time."""

    __tablename__ = "odometer_readings"

    vehicle_id: Mapped[str] = mapped_column(ForeignKey("vehicles.id", ondelete="CASCADE"), index=True)
    date: Mapped[date] = mapped_column(Date)
    mileage: Mapped[int] = mapped_column(Integer)
    note: Mapped[str] = mapped_column(String(255), default="")


class Part(SyncMixin, Base):
    """A saved part number (e.g. the OEM oil filter for this vehicle)."""

    __tablename__ = "parts"

    vehicle_id: Mapped[str] = mapped_column(ForeignKey("vehicles.id", ondelete="CASCADE"), index=True)
    type_key: Mapped[str] = mapped_column(String(64), default="custom")
    name: Mapped[str] = mapped_column(String(128), default="")
    part_number: Mapped[str] = mapped_column(String(64), default="")
    brand: Mapped[str] = mapped_column(String(64), default="")
    notes: Mapped[str] = mapped_column(Text, default="")


class ShoppingItem(SyncMixin, Base):
    """One line of the shopping list (supplies/parts to buy before a job).

    Not an expense: nothing here is money spent.  A purchase becomes an
    expense only when the user records it as a history entry."""

    __tablename__ = "shopping_items"

    # Optional links: a general item ("shop towels") has no vehicle.
    vehicle_id: Mapped[str | None] = mapped_column(ForeignKey("vehicles.id", ondelete="CASCADE"), index=True, nullable=True)
    reminder_id: Mapped[str | None] = mapped_column(String(36), nullable=True)  # the reminder it's for
    part_id: Mapped[str | None] = mapped_column(String(36), nullable=True)  # the saved part it came from
    type_key: Mapped[str] = mapped_column(String(64), default="custom")
    description: Mapped[str] = mapped_column(String(200), default="")
    part_number: Mapped[str] = mapped_column(String(64), default="")  # OEM part number
    spec: Mapped[str] = mapped_column(String(200), default="")  # e.g. "0W-20 full synthetic, 5 qt"
    quantity: Mapped[int] = mapped_column(Integer, default=1)
    purchased: Mapped[bool] = mapped_column(Boolean, default=False)
    notes: Mapped[str] = mapped_column(Text, default="")
    job_id: Mapped[str | None] = mapped_column(String(36), nullable=True)  # the Service Board job it's for (D143)


class Job(SyncMixin, Base):
    """A job on the Service Board (D143): work you plan to do, from "Get parts" to "Done".

    Reminders that are due and open recalls show on the board by themselves; a Job row exists once you act on one
    (or add your own).  Only Done changes anything else: it is the History entry (entry_id) that resets the reminder.
    status: up | parts | in_progress | done.  started_at is when the timer started (in_progress only)."""

    __tablename__ = "jobs"

    vehicle_id: Mapped[str] = mapped_column(ForeignKey("vehicles.id", ondelete="CASCADE"), index=True)
    title: Mapped[str] = mapped_column(String(128), default="")
    type_key: Mapped[str] = mapped_column(String(64), default="custom")
    reminder_id: Mapped[str | None] = mapped_column(String(36), nullable=True)
    recall_id: Mapped[str | None] = mapped_column(String(36), nullable=True)
    status: Mapped[str] = mapped_column(String(12), default="up")
    started_at: Mapped[datetime | None] = mapped_column(UTCDateTime, nullable=True)
    done_at: Mapped[datetime | None] = mapped_column(UTCDateTime, nullable=True)
    entry_id: Mapped[str | None] = mapped_column(String(36), nullable=True)
    notes: Mapped[str] = mapped_column(Text, default="")


class VehicleRecall(SyncMixin, Base):
    """A safety recall NHTSA lists for this vehicle's year/make/model, and
    what the owner knows about it (open / done / doesn't apply to this car).

    The id is fixed per vehicle + campaign (see spec_parts.name_uuid) so the
    phone and the server never create two copies.  Rows added by a lookup
    carry updated_at = 1970 so any edit by the owner always wins."""

    __tablename__ = "vehicle_recalls"

    vehicle_id: Mapped[str] = mapped_column(ForeignKey("vehicles.id", ondelete="CASCADE"), index=True)
    campaign: Mapped[str] = mapped_column(String(16))          # NHTSA campaign number, e.g. 20V012000
    component: Mapped[str] = mapped_column(String(255), default="")
    summary: Mapped[str] = mapped_column(Text, default="")
    consequence: Mapped[str] = mapped_column(Text, default="")
    remedy: Mapped[str] = mapped_column(Text, default="")
    report_date: Mapped[date | None] = mapped_column(Date, nullable=True)
    park_it: Mapped[bool] = mapped_column(Boolean, default=False)  # "don't drive / park outside" warning
    status: Mapped[str] = mapped_column(String(16), default="open")  # open | done | not_applicable
    done_date: Mapped[date | None] = mapped_column(Date, nullable=True)
    entry_id: Mapped[str | None] = mapped_column(String(36), nullable=True)  # the history record of the repair
    notes: Mapped[str] = mapped_column(Text, default="")


# ---------------------------------------------------------------------------
# Pulse (issue #21, D142): what the phone's OBD-II adapter read.  Only the phone
# talks to the car; the server keeps a copy so the web app shows the same data.
# ---------------------------------------------------------------------------
class DiagCode(SyncMixin, Base):
    """One trouble code on one vehicle, from the first time it was read until
    it was cleared (by the owner, or because the car stopped reporting it)."""

    __tablename__ = "diag_codes"

    vehicle_id: Mapped[str] = mapped_column(ForeignKey("vehicles.id", ondelete="CASCADE"), index=True)
    code: Mapped[str] = mapped_column(String(8))                     # P0420
    status: Mapped[str] = mapped_column(String(12), default="stored")  # stored | pending | permanent
    description: Mapped[str] = mapped_column(String(255), default="")
    first_seen: Mapped[datetime] = mapped_column(UTCDateTime, default=utcnow)
    last_seen: Mapped[datetime] = mapped_column(UTCDateTime, default=utcnow)
    mileage: Mapped[int | None] = mapped_column(Integer, nullable=True)
    freeze: Mapped[str] = mapped_column(String(1000), default="")    # "rpm=2140.0;coolant=83.0" (metric)
    cleared_at: Mapped[datetime | None] = mapped_column(UTCDateTime, nullable=True)
    cleared_by: Mapped[str | None] = mapped_column(String(8), nullable=True)  # you | car
    in_history: Mapped[bool] = mapped_column(Boolean, default=False)


class DiagEvent(SyncMixin, Base):
    """"Codes cleared": when, which codes, and the mileage then."""

    __tablename__ = "diag_events"

    vehicle_id: Mapped[str] = mapped_column(ForeignKey("vehicles.id", ondelete="CASCADE"), index=True)
    at: Mapped[datetime] = mapped_column(UTCDateTime, default=utcnow)
    kind: Mapped[str] = mapped_column(String(16), default="cleared")
    codes: Mapped[str] = mapped_column(String(500), default="")      # "P0420,P0171"
    mileage: Mapped[int | None] = mapped_column(Integer, nullable=True)


class ObdSnapshot(SyncMixin, Base):
    """One saved reading of every live value at one moment (about once a
    minute while the phone is connected), for Frodo's charts."""

    __tablename__ = "obd_snapshots"

    vehicle_id: Mapped[str] = mapped_column(ForeignKey("vehicles.id", ondelete="CASCADE"), index=True)
    at: Mapped[datetime] = mapped_column(UTCDateTime, default=utcnow, index=True)
    readings: Mapped[str] = mapped_column(String(1000), default="")  # "rpm=750.0;coolant=90.0" (metric)


# ---------------------------------------------------------------------------
# Manufacturer maintenance schedules (issue #82)
# ---------------------------------------------------------------------------
class ScheduleDoc(SyncMixin, Base):
    """A document the owner added to a vehicle's Service Schedule (an owner's
    manual, a warranty and services guide, a service book), what it says it
    is, and whether the maintenance schedule is in it.

    Everything here was read from the document itself (see schedules.py):
    the title and models as printed, the page and sentence that decided the
    state, and the other document it points to in the manual's own words."""

    __tablename__ = "schedule_docs"

    vehicle_id: Mapped[str] = mapped_column(ForeignKey("vehicles.id", ondelete="CASCADE"), index=True)
    attachment_id: Mapped[str | None] = mapped_column(String(36), nullable=True)
    url: Mapped[str] = mapped_column(String(1000), default="")
    title: Mapped[str] = mapped_column(String(255), default="")        # as printed, e.g. "Warranty and Services Guide"
    doc_type: Mapped[str] = mapped_column(String(32), default="other")  # owners_manual | maintenance_guide | service_book | supplement | other
    models: Mapped[str] = mapped_column(String(255), default="")       # as printed, e.g. "IS 300 AWD, IS 350"
    years: Mapped[str] = mapped_column(String(64), default="")         # e.g. "2022"
    market: Mapped[str] = mapped_column(String(128), default="")
    edition: Mapped[str] = mapped_column(String(128), default="")
    sha256: Mapped[str] = mapped_column(String(64), default="")
    pages: Mapped[int] = mapped_column(Integer, default=0)
    state: Mapped[str] = mapped_column(String(20), default="none_found")  # included | points_elsewhere | partial | none_found
    state_page: Mapped[str] = mapped_column(String(32), default="")
    state_quote: Mapped[str] = mapped_column(Text, default="")
    points_to: Mapped[str] = mapped_column(String(255), default="")
    fit: Mapped[str] = mapped_column(String(16), default="unknown")   # ok | mismatch | unknown
    fit_note: Mapped[str] = mapped_column(Text, default="")            # JSON: [{"field","doc","car","ok"}]
    conditions: Mapped[str] = mapped_column(String(255), default="")  # driving conditions the document names: "towing,dusty"
    markets: Mapped[str] = mapped_column(Text, default="")            # market sections as printed, one per line
    in_use: Mapped[bool] = mapped_column(Boolean, default=True)


class ScheduleItem(SyncMixin, Base):
    """One maintenance line read from a schedule document, with the rule as
    data (schedules.py, catalog/schedule_tests.json), where it was printed,
    and what the owner decided about it."""

    __tablename__ = "schedule_items"

    vehicle_id: Mapped[str] = mapped_column(ForeignKey("vehicles.id", ondelete="CASCADE"), index=True)
    doc_id: Mapped[str] = mapped_column(String(36), index=True)
    name: Mapped[str] = mapped_column(String(255), default="")       # as printed
    action: Mapped[str] = mapped_column(String(16), default="other")
    rule: Mapped[str] = mapped_column(Text, default="{}")            # JSON, see schedules.py
    duty: Mapped[str] = mapped_column(String(32), default="")        # "" = normal; a condition key otherwise
    applies: Mapped[str] = mapped_column(String(255), default="")    # "drivetrain=awd;tires=same_size"
    page: Mapped[str] = mapped_column(String(32), default="")
    quote: Mapped[str] = mapped_column(Text, default="")
    confidence: Mapped[str] = mapped_column(String(16), default="stated")  # stated | review
    review: Mapped[str] = mapped_column(String(16), default="pending")     # pending | accepted | not_applicable
    type_key: Mapped[str | None] = mapped_column(String(64), nullable=True)  # the app service it counts as
    sort: Mapped[int] = mapped_column(Integer, default=0)
    notes: Mapped[str] = mapped_column(Text, default="")


class ScheduleSetting(SyncMixin, Base):
    """A vehicle's answers for its schedule: how it is driven (conditions
    that apply "primarily") and the configuration questions the documents
    ask (drivetrain, market...).  One row per vehicle, with a fixed id."""

    __tablename__ = "schedule_settings"

    vehicle_id: Mapped[str] = mapped_column(ForeignKey("vehicles.id", ondelete="CASCADE"), index=True)
    conditions: Mapped[str] = mapped_column(String(255), default="")  # "towing,dusty"
    answers: Mapped[str] = mapped_column(Text, default="")             # "drivetrain=awd;tires=same_size"


# ---------------------------------------------------------------------------
# Warranty (issue #117)
# ---------------------------------------------------------------------------
class WarrantyItem(SyncMixin, Base):
    """One warranty coverage read from a booklet (warranty.py) and kept by the
    owner: its term, the in-service date and mileage it counts from, and
    where it was printed.  How much is left is worked out when shown
    (web/js/warranty.js, Android domain/Warranty.kt)."""

    __tablename__ = "warranty_items"

    vehicle_id: Mapped[str] = mapped_column(ForeignKey("vehicles.id", ondelete="CASCADE"), index=True)
    attachment_id: Mapped[str | None] = mapped_column(String(36), nullable=True)   # the booklet it came from
    key: Mapped[str] = mapped_column(String(32), default="")          # basic | powertrain | corrosion | emissions...
    name: Mapped[str] = mapped_column(String(128), default="")
    months: Mapped[int | None] = mapped_column(Integer, nullable=True)
    distance: Mapped[int | None] = mapped_column(Integer, nullable=True)  # NULL = unlimited
    unit: Mapped[str] = mapped_column(String(2), default="")             # mi | km ("" when unlimited)
    start_date: Mapped[date | None] = mapped_column(Date, nullable=True)  # in-service date
    start_mileage: Mapped[int | None] = mapped_column(Integer, nullable=True)
    page: Mapped[str] = mapped_column(String(32), default="")
    quote: Mapped[str] = mapped_column(Text, default="")
    sort: Mapped[int] = mapped_column(Integer, default=0)
