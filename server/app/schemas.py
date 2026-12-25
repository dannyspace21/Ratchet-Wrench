"""
schemas.py — the exact shape and limits of data the API accepts and returns.

Every request body is checked against these rules BEFORE it touches the
database (wrong types, over-long text, unknown fields, impossible numbers are
rejected with a clear error).  This is the server-side input validation that
OWASP recommends: never trust what the browser or phone sends.
"""

from __future__ import annotations

import re
import datetime as dt
from typing import Annotated, Literal

from pydantic import BaseModel, ConfigDict, Field, field_validator

from .catalog import spec_keys, spec_sources, type_keys

UUID_RE = r"^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"
UUIDStr = Annotated[str, Field(pattern=UUID_RE)]
Short = Annotated[str, Field(max_length=128)]
Text = Annotated[str, Field(max_length=5000)]
Mileage = Annotated[int, Field(ge=0, le=5_000_000)]
CostCents = Annotated[int, Field(ge=0, le=100_000_000)]  # up to $1,000,000


class Strict(BaseModel):
    """Base for request bodies: unknown fields are an error, text is trimmed."""

    model_config = ConfigDict(extra="forbid", str_strip_whitespace=True)


def _check_url(value: str) -> str:
    """Only plain https:// links (or empty) — blocks javascript: and data: URLs."""
    if value and not re.match(r"^https://[^\s<>\"']+$", value):
        raise ValueError("Links must start with https://")
    return value


# ---------------------------------------------------------------------------
# Auth
# ---------------------------------------------------------------------------
class LoginIn(Strict):
    username: Annotated[str, Field(min_length=1, max_length=64)]
    password: Annotated[str, Field(min_length=1, max_length=256)]
    client: Literal["web", "android"] = "web"


class DeviceRenameIn(Strict):
    """Settings > Connected devices: the name shown for one phone or browser (D171).  Empty = back to its make and model."""

    name: Annotated[str, Field(max_length=40)]


class PairStartIn(Strict):
    """Make a "connect your phone" QR code.  address = how the PHONE reaches
    this server, e.g. http://192.168.1.20:8077 (a guess is used if omitted)."""

    address: Annotated[str, Field(max_length=200)] | None = None


class PairClaimIn(Strict):
    code: Annotated[str, Field(min_length=10, max_length=100)]


class SetupIn(Strict):
    """First-run account creation (desktop app)."""

    token: Annotated[str, Field(min_length=16, max_length=200)]
    username: Annotated[str, Field(min_length=3, max_length=64, pattern=r"^[a-zA-Z0-9_.-]+$")]
    password: Annotated[str, Field(min_length=1, max_length=256)]


class ChangePasswordIn(Strict):
    current_password: Annotated[str, Field(min_length=1, max_length=256)]
    new_password: Annotated[str, Field(min_length=1, max_length=256)]


class ResetPasswordIn(Strict):
    password: Annotated[str, Field(min_length=1, max_length=256)]


class CreateUserIn(Strict):
    username: Annotated[str, Field(min_length=3, max_length=64, pattern=r"^[a-zA-Z0-9_.-]+$")]
    password: Annotated[str, Field(min_length=1, max_length=256)]
    is_admin: bool = False


class SettingsIn(Strict):
    theme: Literal["light", "dark", "system"] | None = None
    distance_unit: Literal["mi", "km"] | None = None
    currency: Annotated[str, Field(pattern=r"^[A-Z]{3}$")] | None = None
    ntfy_enabled: bool | None = None
    # ntfy topics act like passwords: anyone who knows one can read it.
    ntfy_topic: Annotated[str, Field(max_length=64, pattern=r"^[A-Za-z0-9_-]*$")] | None = None
    # Quick Log services (catalog type keys, comma separated); "" puts the usual five back.
    quick_services: Annotated[str, Field(max_length=600, pattern=r"^[a-z0-9_,]*$")] | None = None
    # "Prepared by" on the complete report's cover; "" leaves the line out (issue #86).
    report_name: Annotated[str, Field(max_length=120)] | None = None
    # What a shop charges per hour, in cents (D143); null clears it.
    shop_rate_cents: Annotated[int, Field(ge=0, le=10_000_000)] | None = None


# ---------------------------------------------------------------------------
# Synced records.  All fields optional so the same model serves create,
# partial update and sync.  `id` lets the phone choose the UUID offline.
# ---------------------------------------------------------------------------
class SyncFields(Strict):
    id: UUIDStr | None = None
    updated_at: dt.datetime | None = None
    deleted_at: dt.datetime | None = None


class VehicleIn(SyncFields):
    kind: Literal["car", "motorcycle"] | None = None
    year: Annotated[int, Field(ge=1886, le=2100)] | None = None
    make: Annotated[str, Field(max_length=64)] | None = None
    model: Annotated[str, Field(max_length=64)] | None = None
    trim: Annotated[str, Field(max_length=64)] | None = None
    nickname: Annotated[str, Field(max_length=64)] | None = None
    vin: Annotated[str, Field(max_length=17, pattern=r"^[A-HJ-NPR-Za-hj-npr-z0-9]*$")] | None = None
    current_mileage: Mileage | None = None
    mileage_unit: Literal["mi", "km"] | None = None
    photo_attachment_id: UUIDStr | None = None
    parts_url: Annotated[str, Field(max_length=500)] | None = None
    owners_url: Annotated[str, Field(max_length=500)] | None = None
    notes: Text | None = None
    purchase_price_cents: CostCents | None = None
    purchase_date: dt.date | None = None
    purchase_mileage: Mileage | None = None
    purchase_type: Literal["", "new", "used", "leased", "gifted", "other"] | None = None

    @field_validator("parts_url", "owners_url")
    @classmethod
    def safe_links(cls, v):
        return _check_url(v) if v else v

    @field_validator("vin")
    @classmethod
    def upper_vin(cls, v):
        return v.upper() if v else v


class SpecIn(SyncFields):
    vehicle_id: UUIDStr | None = None
    key: Annotated[str, Field(max_length=64)] | None = None
    value: Annotated[str, Field(max_length=255)] | None = None
    source: str | None = None

    @field_validator("key")
    @classmethod
    def known_key(cls, v):
        if v is not None and v not in spec_keys():
            raise ValueError("Unknown spec field")
        return v

    @field_validator("source")
    @classmethod
    def known_source(cls, v):
        if v is not None and v not in spec_sources():
            raise ValueError("Unknown spec source")
        return v


def _known_type(v):
    if v is not None and v not in type_keys():
        raise ValueError("Unknown maintenance/repair type")
    return v


# The classes of history entry (issue #18); catalog.json lists the same keys as "entry_kinds".
EntryKind = Literal["maintenance", "repair", "inspection", "expense"]
ENTRY_KINDS = ("maintenance", "repair", "inspection", "expense")


class EntryIn(SyncFields):
    vehicle_id: UUIDStr | None = None
    kind: EntryKind | None = None
    type_key: str | None = None
    custom_type: Annotated[str, Field(max_length=64)] | None = None
    date: dt.date | None = None
    mileage: Mileage | None = None
    description: Annotated[str, Field(max_length=500)] | None = None
    parts_used: Text | None = None
    cost_cents: CostCents | None = None
    parts_cost_cents: CostCents | None = None
    labor_cost_cents: CostCents | None = None
    other_cost_cents: CostCents | None = None
    performed_by: Literal["diy", "shop"] | None = None
    shop_name: Short | None = None
    notes: Text | None = None
    source: Literal["manual", "carfax"] | None = None
    kind_confirmed: bool | None = None
    minutes: Annotated[int, Field(ge=0, le=100_000)] | None = None

    @field_validator("type_key")
    @classmethod
    def valid_type(cls, v):
        return _known_type(v)


class EntryPartIn(SyncFields):
    """A part the owner says was installed in an entry."""

    vehicle_id: UUIDStr | None = None
    entry_id: UUIDStr | None = None
    name: Short | None = None
    brand: Annotated[str, Field(max_length=64)] | None = None
    part_number: Annotated[str, Field(max_length=64)] | None = None
    origin: Literal["oem", "aftermarket", "unknown"] | None = None
    quantity: Annotated[int, Field(ge=1, le=999)] | None = None
    unit_cost_cents: CostCents | None = None
    notes: Text | None = None
    part_id: UUIDStr | None = None


class ReminderIn(SyncFields):
    vehicle_id: UUIDStr | None = None
    type_key: str | None = None
    title: Short | None = None
    interval_miles: Annotated[int, Field(ge=1, le=1_000_000)] | None = None
    interval_months: Annotated[int, Field(ge=1, le=240)] | None = None
    last_done_date: dt.date | None = None
    last_done_mileage: Mileage | None = None
    enabled: bool | None = None
    notes: Text | None = None

    @field_validator("type_key")
    @classmethod
    def valid_type(cls, v):
        return _known_type(v)


class OdometerIn(SyncFields):
    vehicle_id: UUIDStr | None = None
    date: dt.date | None = None
    mileage: Mileage | None = None
    note: Annotated[str, Field(max_length=255)] | None = None


class PartIn(SyncFields):
    vehicle_id: UUIDStr | None = None
    type_key: str | None = None
    name: Short | None = None
    part_number: Annotated[str, Field(max_length=64)] | None = None
    brand: Annotated[str, Field(max_length=64)] | None = None
    notes: Text | None = None

    @field_validator("type_key")
    @classmethod
    def valid_type(cls, v):
        return _known_type(v)


class ShoppingItemIn(SyncFields):
    """A shopping-list line.  vehicle_id may be null (a general item)."""

    vehicle_id: UUIDStr | None = None
    reminder_id: UUIDStr | None = None
    part_id: UUIDStr | None = None
    type_key: str | None = None
    description: Annotated[str, Field(max_length=200)] | None = None
    part_number: Annotated[str, Field(max_length=64)] | None = None
    spec: Annotated[str, Field(max_length=200)] | None = None
    quantity: Annotated[int, Field(ge=1, le=999)] | None = None
    purchased: bool | None = None
    notes: Text | None = None
    job_id: UUIDStr | None = None

    @field_validator("type_key")
    @classmethod
    def valid_type(cls, v):
        return _known_type(v)


class JobIn(SyncFields):
    """A Service Board job (D143)."""

    vehicle_id: UUIDStr | None = None
    title: Annotated[str, Field(max_length=128)] | None = None
    type_key: str | None = None
    reminder_id: UUIDStr | None = None
    recall_id: UUIDStr | None = None
    status: Literal["up", "parts", "in_progress", "done"] | None = None
    started_at: dt.datetime | None = None
    done_at: dt.datetime | None = None
    entry_id: UUIDStr | None = None
    notes: Text | None = None

    @field_validator("type_key")
    @classmethod
    def valid_type(cls, v):
        return _known_type(v)


class RecallIn(SyncFields):
    """A vehicle's recall: lookup fields + what the owner knows about it."""

    vehicle_id: UUIDStr | None = None
    campaign: Annotated[str, Field(pattern=r"^[0-9A-Z]{4,16}$")] | None = None
    component: Annotated[str, Field(max_length=255)] | None = None
    summary: Text | None = None
    consequence: Text | None = None
    remedy: Text | None = None
    report_date: dt.date | None = None
    park_it: bool | None = None
    status: Literal["open", "done", "not_applicable"] | None = None
    done_date: dt.date | None = None
    entry_id: UUIDStr | None = None
    notes: Text | None = None


class AttachmentIn(SyncFields):
    """Metadata changes only (caption, links); the file itself is uploaded
    through POST /api/attachments."""

    vehicle_id: UUIDStr | None = None
    entry_id: UUIDStr | None = None
    category: Literal["photo", "receipt", "sticker", "manual", "vehicle_photo", "carfax"] | None = None
    caption: Annotated[str, Field(max_length=255)] | None = None


class ScheduleDocIn(SyncFields):
    """A schedule document. Clients change only in_use (and delete); the rest is set by the server's reader."""

    vehicle_id: UUIDStr | None = None
    attachment_id: UUIDStr | None = None
    url: Annotated[str, Field(max_length=1000)] | None = None
    title: Annotated[str, Field(max_length=255)] | None = None
    doc_type: Literal["owners_manual", "maintenance_guide", "service_book", "supplement", "other"] | None = None
    models: Annotated[str, Field(max_length=255)] | None = None
    years: Annotated[str, Field(max_length=64)] | None = None
    market: Annotated[str, Field(max_length=128)] | None = None
    edition: Annotated[str, Field(max_length=128)] | None = None
    sha256: Annotated[str, Field(max_length=64)] | None = None
    pages: Annotated[int, Field(ge=0, le=100000)] | None = None
    state: Literal["included", "points_elsewhere", "partial", "none_found"] | None = None
    state_page: Annotated[str, Field(max_length=32)] | None = None
    state_quote: Text | None = None
    points_to: Annotated[str, Field(max_length=255)] | None = None
    fit: Literal["ok", "mismatch", "unknown"] | None = None
    fit_note: Text | None = None
    conditions: Annotated[str, Field(pattern=r"^[a-z0-9_,]{0,255}$")] | None = None
    markets: Text | None = None
    in_use: bool | None = None


class ScheduleItemIn(SyncFields):
    """One schedule line: the owner reviews it, links it to a service, or says it doesn't apply."""

    vehicle_id: UUIDStr | None = None
    doc_id: UUIDStr | None = None
    name: Annotated[str, Field(min_length=1, max_length=255)] | None = None
    action: Annotated[str, Field(pattern=r"^[a-z_]{1,16}$")] | None = None
    rule: Annotated[str, Field(max_length=2000)] | None = None
    duty: Annotated[str, Field(pattern=r"^[a-z0-9_]{0,32}$")] | None = None
    applies: Annotated[str, Field(pattern=r"^[a-z0-9_=;]{0,255}$")] | None = None
    page: Annotated[str, Field(max_length=32)] | None = None
    quote: Text | None = None
    confidence: Literal["stated", "review"] | None = None
    review: Literal["pending", "accepted", "not_applicable"] | None = None
    type_key: Annotated[str, Field(pattern=r"^[a-z0-9_]{1,64}$")] | None = None
    sort: Annotated[int, Field(ge=0, le=1000000)] | None = None
    notes: Text | None = None

    @field_validator("rule")
    @classmethod
    def rule_is_json(cls, v):
        if v is not None:
            from .schedules import check_rule
            check_rule(v)
        return v


class ScheduleSettingIn(SyncFields):
    vehicle_id: UUIDStr | None = None
    conditions: Annotated[str, Field(pattern=r"^[a-z0-9_,]{0,255}$")] | None = None
    answers: Annotated[str, Field(pattern=r"^[a-z0-9_=;]{0,1000}$")] | None = None


class WarrantyItemIn(SyncFields):
    """One warranty coverage (issue #117)."""

    vehicle_id: UUIDStr | None = None
    attachment_id: UUIDStr | None = None
    key: Annotated[str, Field(pattern=r"^[a-z0-9_]{0,32}$")] | None = None
    name: Annotated[str, Field(min_length=1, max_length=128)] | None = None
    months: Annotated[int, Field(ge=1, le=600)] | None = None
    distance: Annotated[int, Field(ge=1, le=10_000_000)] | None = None
    unit: Literal["mi", "km", ""] | None = None
    start_date: dt.date | None = None
    start_mileage: Mileage | None = None
    page: Annotated[str, Field(max_length=32)] | None = None
    quote: Text | None = None
    sort: Annotated[int, Field(ge=0, le=1000000)] | None = None


DTC = Annotated[str, Field(pattern=r"^[PCBU][0-3][0-9A-F]{3}$")]
# "rpm=750.0;coolant=90.0": known keys only, numbers only (nothing a page could show as markup).
READINGS = Annotated[str, Field(pattern=r"^([a-z0-9_]{1,16}=-?[0-9]+(\.[0-9]+)?([eE]-?[0-9]+)?(;|$))*$", max_length=1000)]


class DiagCodeIn(SyncFields):
    """A trouble code the phone's adapter read (Pulse, D142)."""

    vehicle_id: UUIDStr | None = None
    code: DTC | None = None
    status: Literal["stored", "pending", "permanent"] | None = None
    description: Annotated[str, Field(max_length=255)] | None = None
    first_seen: dt.datetime | None = None
    last_seen: dt.datetime | None = None
    mileage: Annotated[int, Field(ge=0, le=10_000_000)] | None = None
    freeze: READINGS | None = None
    cleared_at: dt.datetime | None = None
    cleared_by: Literal["you", "car"] | None = None
    in_history: bool | None = None


class DiagEventIn(SyncFields):
    vehicle_id: UUIDStr | None = None
    at: dt.datetime | None = None
    kind: Literal["cleared", "outside"] | None = None   # outside = cleared by something other than the app
    codes: Annotated[str, Field(pattern=r"^([PCBU][0-3][0-9A-F]{3}(,|$))*$", max_length=500)] | None = None
    mileage: Annotated[int, Field(ge=0, le=10_000_000)] | None = None


class ObdSnapshotIn(SyncFields):
    vehicle_id: UUIDStr | None = None
    at: dt.datetime | None = None
    readings: READINGS | None = None


class SyncPushIn(Strict):
    """A batch of changes from the phone.  Max 500 records per kind per call."""

    vehicles: Annotated[list[VehicleIn], Field(max_length=500)] = []
    specs: Annotated[list[SpecIn], Field(max_length=500)] = []
    entries: Annotated[list[EntryIn], Field(max_length=500)] = []
    entry_parts: Annotated[list[EntryPartIn], Field(max_length=500)] = []
    reminders: Annotated[list[ReminderIn], Field(max_length=500)] = []
    odometer: Annotated[list[OdometerIn], Field(max_length=500)] = []
    parts: Annotated[list[PartIn], Field(max_length=500)] = []
    attachments: Annotated[list[AttachmentIn], Field(max_length=500)] = []
    shopping: Annotated[list[ShoppingItemIn], Field(max_length=500)] = []
    recalls: Annotated[list[RecallIn], Field(max_length=500)] = []
    schedule_docs: Annotated[list[ScheduleDocIn], Field(max_length=500)] = []
    schedule_items: Annotated[list[ScheduleItemIn], Field(max_length=2000)] = []
    schedule_settings: Annotated[list[ScheduleSettingIn], Field(max_length=500)] = []
    diag_codes: Annotated[list[DiagCodeIn], Field(max_length=500)] = []
    diag_events: Annotated[list[DiagEventIn], Field(max_length=500)] = []
    obd_snapshots: Annotated[list[ObdSnapshotIn], Field(max_length=2000)] = []
    jobs: Annotated[list[JobIn], Field(max_length=500)] = []
    warranty_items: Annotated[list[WarrantyItemIn], Field(max_length=500)] = []


class StickerFieldIn(Strict):
    key: str
    value: Annotated[str, Field(max_length=255)]

    @field_validator("key")
    @classmethod
    def known(cls, v):
        if v != "vin" and v not in spec_keys():
            raise ValueError("Unknown field")
        return v


class StickerApplyIn(Strict):
    """The fields the user approved on the sticker review screen."""

    fields: Annotated[list[StickerFieldIn], Field(max_length=60)]


class CarfaxEntryIn(Strict):
    date: dt.date
    mileage: Mileage | None = None
    type_key: str = "custom"
    custom_type: Annotated[str, Field(max_length=64)] = ""
    kind: Literal["maintenance", "repair"] = "maintenance"
    description: Annotated[str, Field(max_length=500)] = ""
    shop_name: Short = ""
    performed_by: Literal["diy", "shop"] = "shop"
    notes: Text = ""
    cost_cents: CostCents | None = None

    @field_validator("type_key")
    @classmethod
    def valid_type(cls, v):
        return _known_type(v)


class CarfaxApplyIn(Strict):
    entries: Annotated[list[CarfaxEntryIn], Field(max_length=1000)]
    # Add an odometer reading for each dated mileage in the report.
    update_odometer: bool = True
    # Move reminders' "last done" forward, and create reminders (with
    # typical, editable intervals) for routine maintenance that has none.
    update_reminders: bool = True
    # Delete entries from EARLIER Carfax imports of this vehicle first
    # (for redoing an import that went wrong).
    replace_previous: bool = False


class VinDecodeIn(Strict):
    vin: Annotated[str, Field(min_length=11, max_length=20)]
