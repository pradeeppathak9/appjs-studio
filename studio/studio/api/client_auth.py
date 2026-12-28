"""Sign-in, profile, credits and plans for an app's end users (e.g. people using Reelify).

Every call sends the app's `X-App-Key` (and `X-Device-Id`). After sign-in, calls also send the
user's session as `Authorization: Bearer cas_...`."""

from dataclasses import asdict

from fastapi import APIRouter, Depends, Request, Response

from studio.api.auth import client_ip
from studio.api.schemas import (
    AppClientConfig,
    AppInfo,
    AppleSignInIn,
    AppleTopUpPackOut,
    AppUserOut,
    CreditEntryOut,
    FirebaseSignInIn,
    GoogleSignInIn,
    MeUpdate,
    OtpSendIn,
    OtpSendOut,
    OtpVerifyIn,
    PaymentConfig,
    PlanOut,
    PlanRef,
    SignInMethods,
    SignInOut,
    SubscriptionOut,
    TopUpOfferOut,
    TrialStartIn,
)
from studio.apps.service import AppPrincipal
from studio.deps import AppState, app_key, get_state, signed_in_app_user
from studio.endusers.service import SignIn
from studio.endusers.topups import topup_offer
from studio.errors import Gone

router = APIRouter(prefix="/v1/app", tags=["app clients: sign-in and account"])


# ---- serializers (also used by the admin console) ------------------------------------------------


def subscription_out(sub, plan) -> SubscriptionOut:
    return SubscriptionOut(
        id=sub.id,
        plan=PlanRef(id=plan.id, slug=plan.slug, name=plan.name),
        status=sub.status,
        provider=sub.provider,
        trial=sub.trial_ends_at is not None or sub.provider == "trial",
        trial_ends_at=sub.trial_ends_at,
        current_period_start=sub.current_period_start,
        current_period_end=sub.current_period_end,
        next_credit_grant_at=sub.next_credit_grant_at,
        cancel_at_period_end=sub.cancel_at_period_end,
        created_at=sub.created_at,
    )


def user_fields(user, active: tuple | None, trial_used: bool = False) -> dict:
    return {
        "id": user.id,
        "name": user.name,
        "email": user.email,
        "phone": user.phone,
        "photo_url": user.photo_url,
        "sign_in": "google" if user.google_sub else ("apple" if user.apple_sub else "phone"),
        "credits": user.credits,
        "subscription": subscription_out(*active) if active else None,
        "trial_used": trial_used,
        "created_at": user.created_at,
    }


async def me_out(state: AppState, user) -> AppUserOut:
    active = (await state.billing.active_subscriptions([user.id])).get(user.id)
    trial_used = user.id in await state.billing.trial_users([user.id])
    return AppUserOut(**user_fields(user, active, trial_used))


def entry_out(e) -> CreditEntryOut:
    return CreditEntryOut(
        id=e.id, delta=e.delta, reason=e.reason, note=e.note, job_id=e.job_id, created_at=e.created_at
    )


def plan_out(p) -> PlanOut:
    return PlanOut(
        id=p.id,
        slug=p.slug,
        name=p.name,
        description=p.description,
        price_minor=p.price_minor,
        currency=p.currency,
        billing_period=p.billing_period,
        credits_per_month=p.credits_per_month,
        badge=p.badge,
        trial_enabled=p.trial_enabled,
        trial_days=p.trial_days,
        trial_credits=p.trial_credits,
        trial_price_minor=p.trial_price_minor,
        google_play_product_id=p.google_play_product_id,
        google_play_base_plan_id=p.google_play_base_plan_id,
        apple_product_id=p.apple_product_id,
    )


async def sign_in_out(state: AppState, r: SignIn) -> SignInOut:
    return SignInOut(
        token=r.token, expires_at=r.expires_at, is_new=r.is_new, user=await me_out(state, r.user)
    )


# ---- routes -------------------------------------------------------------------------------------


@router.get("", response_model=AppClientConfig)
async def app_config(a: AppPrincipal = Depends(app_key)):
    """Call on start: which sign-in buttons to show, and whether sign-in is needed for templates."""
    app = a.app
    return AppClientConfig(
        app=AppInfo(slug=app.slug, name=app.name, description=app.description, platform=app.platform),
        sign_in=SignInMethods(
            google=app.auth_google_enabled,
            apple=bool(app.auth_apple_enabled and app.apple_bundle_id),
            phone=app.auth_phone_enabled,
            google_client_id=(app.google_client_ids or [None])[0] if app.auth_google_enabled else None,
            phone_provider=app.phone_provider if app.auth_phone_enabled else None,
            firebase_project_id=app.firebase_project_id
            if app.auth_phone_enabled and app.phone_provider == "firebase"
            else None,
        ),
        require_login=app.require_login,
        payments=PaymentConfig(
            # "none" until the app is connected to autorev: the client then shows "coming soon"
            provider=app.payment_provider if app.autorev_app_id and app.autorev_api_key_enc else "none",
            google_play=bool(
                app.google_play_enabled and app.google_play_package and app.google_play_service_account_enc
            ),
            apple_iap=bool(app.apple_iap_enabled and app.apple_bundle_id),
            topup=TopUpOfferOut(**asdict(offer)) if (offer := topup_offer(app)) else None,
            apple_topup_packs=[
                AppleTopUpPackOut(**p)
                for p in (app.apple_iap_topup_packs or [])
                if app.apple_iap_enabled and app.apple_bundle_id and p.get("product_id") and p.get("credits")
            ],
        ),
    )


@router.post("/auth/google", response_model=SignInOut)
async def sign_in_google(
    body: GoogleSignInIn, a: AppPrincipal = Depends(app_key), state: AppState = Depends(get_state)
):
    """Exchange a Google ID token (Credential Manager, requested for this app's Web client id) for
    a session. Creates the account on first sign-in."""
    return await sign_in_out(state, await state.endusers.sign_in_google(a.app, body.id_token, a.device_id))


@router.post("/auth/apple", response_model=SignInOut)
async def sign_in_apple(
    body: AppleSignInIn, a: AppPrincipal = Depends(app_key), state: AppState = Depends(get_state)
):
    """Exchange a Sign in with Apple identityToken JWT for a session. Creates the account on first
    sign-in (saving optional `name` sent by Apple on first authorization)."""
    r = await state.endusers.sign_in_apple(a.app, body.id_token, a.device_id, name=body.name)
    return await sign_in_out(state, r)


@router.post("/auth/firebase", response_model=SignInOut)
async def sign_in_firebase(
    body: FirebaseSignInIn, a: AppPrincipal = Depends(app_key), state: AppState = Depends(get_state)
):
    """Exchange the Firebase ID token of a phone sign-in (Firebase Auth on the device) for a session.
    Only when `sign_in.phone_provider` is `firebase`. Creates the account on first sign-in."""
    r = await state.endusers.sign_in_firebase(a.app, body.id_token, a.device_id)
    return await sign_in_out(state, r)


@router.post("/auth/otp/send", response_model=OtpSendOut)
async def otp_send(
    body: OtpSendIn,
    request: Request,
    a: AppPrincipal = Depends(app_key),
    state: AppState = Depends(get_state),
):
    """Text a 6-digit code to the number. Limited per number, device and network (429)."""
    ch, phone = await state.endusers.send_otp(a.app, body.phone, a.device_id, client_ip(request))
    st = state.settings
    return OtpSendOut(
        challenge_id=ch.id, phone=phone, expires_in_s=st.otp_ttl_s, resend_after_s=st.otp_resend_after_s
    )


@router.post("/auth/otp/verify", response_model=SignInOut)
async def otp_verify(
    body: OtpVerifyIn, a: AppPrincipal = Depends(app_key), state: AppState = Depends(get_state)
):
    """Check the code; on success, a session (and the account on first sign-in)."""
    r = await state.endusers.verify_otp(a.app, body.challenge_id, body.code, a.device_id)
    return await sign_in_out(state, r)


@router.post("/auth/logout", status_code=204)
async def logout(
    request: Request, _: AppPrincipal = Depends(signed_in_app_user), state: AppState = Depends(get_state)
):
    await state.endusers.logout(request.headers["authorization"][7:].strip())
    return Response(status_code=204)


@router.get("/me", response_model=AppUserOut)
async def me(a: AppPrincipal = Depends(signed_in_app_user), state: AppState = Depends(get_state)):
    """The signed-in user, their credit balance and active subscription."""
    return await me_out(state, a.user)


@router.patch("/me", response_model=AppUserOut)
async def update_me(
    body: MeUpdate, a: AppPrincipal = Depends(signed_in_app_user), state: AppState = Depends(get_state)
):
    return await me_out(state, await state.endusers.rename(a.user, body.name))


@router.delete("/me", status_code=204)
async def delete_me(a: AppPrincipal = Depends(signed_in_app_user), state: AppState = Depends(get_state)):
    """Delete the account: personal data is removed and every session ends. Remaining credits are lost.
    A paid subscription and any open checkout are revoked at autorev first; if that fails (502), the
    account is kept so the user can try again."""
    await state.payments.stop_for_deleted_account(a.app, a.user)
    await state.endusers.delete_account(a.user)
    return Response(status_code=204)


@router.get("/me/credits", response_model=list[CreditEntryOut])
async def my_credits(
    limit: int = 50, a: AppPrincipal = Depends(signed_in_app_user), state: AppState = Depends(get_state)
):
    """Credit history, newest first: grants, generations, refunds."""
    return [entry_out(e) for e in await state.billing.history(a.user.id, limit)]


@router.get("/plans", response_model=list[PlanOut])
async def plans(a: AppPrincipal = Depends(app_key), state: AppState = Depends(get_state)):
    """The app's plans, in display order (for the Subscribe screen)."""
    return [plan_out(p) for p in await state.billing.plans(a.app.id, active_only=True)]


@router.post("/me/trial", response_model=AppUserOut, status_code=201, deprecated=True)
async def start_trial(
    body: TrialStartIn, a: AppPrincipal = Depends(signed_in_app_user), state: AppState = Depends(get_state)
):
    """Withdrawn: there are no free trials any more (410 `gone`). A plan's trial is paid and starts at
    checkout (`POST /v1/app/subscriptions`); new users get the app's signup credits instead."""
    raise Gone("there is no free trial; subscribe to start the plan's trial")
