package com.appjs.restyle.data

import android.content.Context
import android.os.Bundle
import com.appjs.restyle.BuildConfig
import com.facebook.appevents.AppEventsConstants
import com.facebook.appevents.AppEventsLogger
import java.math.BigDecimal
import java.util.Currency

/**
 * Tells Meta what people do after installing, so its ads can look for people who start the paid trial.
 * Installs and opens are logged by the SDK itself. Only release builds with `meta.appId` send anything
 * ([BuildConfig.META_EVENTS]). Never pass a name, email, phone number or photo here: the privacy
 * policy says Meta doesn't get them.
 *
 * Razorpay checkouts only: the SDK logs Google Play Billing purchases by itself.
 */
class MetaEvents(private val context: Context, private val store: LocalStore) {
    private val logger by lazy { AppEventsLogger.newLogger(context) }

    fun signedUp() = log(AppEventsConstants.EVENT_NAME_COMPLETED_REGISTRATION)

    /** A checkout was opened. Its outcome goes to [settled], maybe on a later launch. */
    fun checkoutStarted(order: PaymentOrder) {
        store.unreportedOrder = order.id
        log(AppEventsConstants.EVENT_NAME_INITIATED_CHECKOUT, order)
    }

    /**
     * The latest state of [order]. Once it's active, logs StartTrial (or Subscribe when it had no trial)
     * exactly once, however many places see it activate.
     */
    fun settled(order: PaymentOrder) {
        if (order.status == "pending" || store.unreportedOrder != order.id) return
        store.unreportedOrder = null
        if (order.status != "active") return
        log(
            if (order.trialDays != null) AppEventsConstants.EVENT_NAME_START_TRIAL
            else AppEventsConstants.EVENT_NAME_SUBSCRIBE,
            order,
        )
        if (BuildConfig.META_EVENTS) runCatching { logger.flush() }
    }

    private fun log(event: String, order: PaymentOrder? = null) {
        if (!BuildConfig.META_EVENTS) return
        // ads tracking must never get in the way of the app
        runCatching {
            if (order == null) {
                logger.logEvent(event)
            } else {
                val params = Bundle().apply {
                    putString(AppEventsConstants.EVENT_PARAM_CURRENCY, Currency.getInstance(order.currency).currencyCode)
                    putString(AppEventsConstants.EVENT_PARAM_ORDER_ID, order.id)
                }
                logger.logEvent(event, BigDecimal(order.amountMinor).movePointLeft(2).toDouble(), params)
            }
        }.onFailure { android.util.Log.w("Restyle", "couldn't log $event to Meta", it) }
    }
}
