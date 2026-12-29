from sqlalchemy import BigInteger, Column, DateTime, ForeignKey, Index, Integer, String, func
from sqlalchemy.dialects.postgresql import JSONB
from sqlalchemy.orm import relationship

from app.database import Base


class CashfreeApp(Base):
    __tablename__ = "cashfree_apps"

    app_id = Column(String, ForeignKey("apps.id", ondelete="CASCADE"), primary_key=True)
    cashfree_client_id = Column(String, nullable=True)
    cashfree_client_secret = Column(String, nullable=True)
    cashfree_webhook_secret = Column(String, nullable=True)
    cashfree_environment = Column(String, default="SANDBOX")  # SANDBOX | PRODUCTION


class CashfreeSubscription(Base):
    __tablename__ = "cashfree_subscriptions"

    id = Column(String, primary_key=True)            # merchant-generated UUID hex (also Cashfree subscription_id)
    app_id = Column(String, ForeignKey("apps.id"), nullable=False)
    phone_number = Column(String, nullable=False)
    name = Column(String, nullable=False)
    email = Column(String, nullable=True)
    external_ref = Column(String(200), nullable=True)
    notes = Column(JSONB, nullable=True)

    amount = Column(Integer, nullable=False)          # in paise
    max_amount = Column(Integer, nullable=True)
    amount_type = Column(String, default="FIXED")     # FIXED | VARIABLE

    frequency = Column(String, nullable=False)        # DAILY | WEEKLY | MONTHLY | ... | ON_DEMAND
    method = Column(String, default="upi")            # upi | emandate | card

    state = Column(String, default="INITIATED", index=True)
    # INITIATED -> AUTHORIZATION_PENDING -> ACTIVE -> HALTED / CANCELLED
    #                                    -> FAILED / EXPIRED

    cf_subscription_id = Column(String, nullable=True)       # Cashfree's internal sub id
    subscription_session_id = Column(String, nullable=True)  # passed to Cashfree Android/Web SDK

    next_payment_date = Column(BigInteger, nullable=True)    # epoch ms (UTC midnight)
    last_payment_status = Column(String, nullable=True)
    total_payments = Column(Integer, default=0)

    first_payment_amount = Column(Integer, nullable=True)    # in paise
    first_payment_id = Column(String, nullable=True)
    first_paid_at = Column(DateTime(timezone=True), nullable=True)

    trail_days = Column(Integer, default=0)
    expire_at = Column(BigInteger, nullable=True)            # epoch ms

    created_at = Column(DateTime(timezone=True), server_default=func.now())

    __table_args__ = (
        Index("ix_cashfree_subs_app_created", "app_id", created_at.desc()),
        Index("ix_cashfree_subs_app_phone", "app_id", "phone_number"),
        Index(
            "ix_cashfree_subs_app_external_ref",
            "app_id",
            "external_ref",
            postgresql_where=(external_ref.isnot(None)),
        ),
        Index(
            "ix_cashfree_subs_app_cf_id",
            "app_id",
            "cf_subscription_id",
            postgresql_where=(cf_subscription_id.isnot(None)),
        ),
        Index(
            "ix_cashfree_subs_active_next_payment",
            "app_id",
            "next_payment_date",
            postgresql_where=(state == "ACTIVE"),
        ),
    )

    app = relationship("App")
    transactions = relationship(
        "CashfreeTransaction", back_populates="subscription", cascade="all, delete-orphan"
    )


class CashfreePayment(Base):
    """A one-time payment (e.g. a pack of coins): one Cashfree PG order, no mandate."""

    __tablename__ = "cashfree_payments"

    id = Column(String, primary_key=True)            # merchant-generated UUID hex (also Cashfree order_id)
    app_id = Column(String, ForeignKey("apps.id", ondelete="CASCADE"), nullable=False)
    phone_number = Column(String, nullable=False)
    name = Column(String, nullable=False)
    email = Column(String, nullable=True)
    external_ref = Column(String(200), nullable=True)
    notes = Column(JSONB, nullable=True)

    amount = Column(Integer, nullable=False)          # in paise
    state = Column(String, nullable=False, default="PENDING")
    # PENDING -> PAID | FAILED | EXPIRED

    cf_order_id = Column(String, nullable=True)
    payment_session_id = Column(String, nullable=True)
    cf_payment_id = Column(String, nullable=True)

    created_at = Column(DateTime(timezone=True), server_default=func.now())
    paid_at = Column(DateTime(timezone=True), nullable=True)

    __table_args__ = (
        Index("ix_cashfree_payments_app_created", "app_id", created_at.desc()),
        Index(
            "ix_cashfree_payments_cf_order",
            "cf_order_id",
            unique=True,
            postgresql_where=(cf_order_id.isnot(None)),
        ),
    )

    app = relationship("App")


class CashfreeTransaction(Base):
    __tablename__ = "cashfree_transactions"

    id = Column(String, primary_key=True)             # merchant-generated charge payment_id
    subscription_id = Column(String, ForeignKey("cashfree_subscriptions.id"), nullable=False)

    amount = Column(Integer, nullable=False)          # in paise
    state = Column(String, default="INITIATED", index=True)
    # NOTIFIED -> INITIATED -> SUCCESS / FAILED

    payment_due_date = Column(BigInteger, nullable=True)

    cf_payment_id = Column(String, nullable=True)

    request_payload = Column(JSONB, nullable=True)
    response_payload = Column(JSONB, nullable=True)

    created_at = Column(DateTime(timezone=True), server_default=func.now())

    __table_args__ = (
        Index("ix_cashfree_txn_cf_payment", "cf_payment_id"),
        Index("ix_cashfree_txn_sub_created", "subscription_id", created_at.desc()),
        Index("ix_cashfree_txn_sub_due", "subscription_id", "payment_due_date"),
        Index(
            "ix_cashfree_txn_unsettled",
            created_at,
            postgresql_where=state.in_(["NOTIFIED", "INITIATED"]),
        ),
    )

    subscription = relationship("CashfreeSubscription", back_populates="transactions")
