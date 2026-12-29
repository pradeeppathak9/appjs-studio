package com.appjs.mirra.data

import android.app.Activity
import com.cashfree.pg.api.CFPaymentGatewayService
import com.cashfree.pg.core.api.CFSession
import com.cashfree.pg.core.api.CFSubscriptionSession
import com.cashfree.pg.core.api.callback.CFCheckoutResponseCallback
import com.cashfree.pg.core.api.callback.CFSubscriptionResponseCallback
import com.cashfree.pg.core.api.exception.CFException
import com.cashfree.pg.core.api.subscription.CFSubscriptionPayment
import com.cashfree.pg.core.api.utils.CFErrorResponse
import com.cashfree.pg.core.api.utils.CFSubscriptionResponse
import com.cashfree.pg.core.api.webcheckout.CFWebCheckoutPayment
import kotlinx.coroutines.CompletableDeferred
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Cashfree Android SDK (`com.cashfree.pg:api:2.8.1`) wrapper for both ON_DEMAND UPI Autopay
 * subscriptions (`CFSubscriptionPayment` via `doSubscriptionPayment`) and one-time coin top-ups
 * (`CFWebCheckoutPayment` via `doPayment`).
 *
 * The outcome is only a hint: final subscription/top-up state is always polled from Studio.
 */
object CashfreeCheckout {

    private fun isCancel(err: CFErrorResponse?): Boolean {
        val code = err?.code.orEmpty().lowercase()
        val msg = err?.message.orEmpty().lowercase()
        return "cancel" in code || "cancel" in msg || "dropped" in code || "abort" in msg
    }

    suspend fun openSubscription(activity: Activity, order: CashfreeSubscriptionOrder): CheckoutOutcome {
        val deferred = CompletableDeferred<CheckoutOutcome>()
        val settled = AtomicBoolean(false)
        fun finish(outcome: CheckoutOutcome) {
            if (settled.compareAndSet(false, true)) deferred.complete(outcome)
        }
        try {
            val service = CFPaymentGatewayService.getInstance()
            service.setSubscriptionCheckoutCallback(object : CFSubscriptionResponseCallback {
                override fun onSubscriptionVerify(cfSubscriptionResponse: CFSubscriptionResponse) {
                    finish(CheckoutOutcome.Authorised)
                }

                override fun onSubscriptionFailure(cfErrorResponse: CFErrorResponse) {
                    finish(if (isCancel(cfErrorResponse)) CheckoutOutcome.Dismissed else CheckoutOutcome.Failed)
                }
            })
            val env = if (order.environment.equals("PRODUCTION", ignoreCase = true)) {
                CFSubscriptionSession.Environment.PRODUCTION
            } else {
                CFSubscriptionSession.Environment.SANDBOX
            }
            val session = CFSubscriptionSession.CFSubscriptionSessionBuilder()
                .setEnvironment(env)
                .setSubscriptionSessionID(order.subscriptionSessionId)
                .setSubscriptionId(order.subscriptionId)
                .build()
            val payment = CFSubscriptionPayment.CFSubscriptionCheckoutBuilder()
                .setSubscriptionSession(session)
                .build()
            activity.runOnUiThread {
                runCatching { service.doSubscriptionPayment(activity, payment) }
                    .onFailure { finish(CheckoutOutcome.Failed) }
            }
        } catch (_: CFException) {
            finish(CheckoutOutcome.Failed)
        } catch (_: Throwable) {
            finish(CheckoutOutcome.Failed)
        }
        return deferred.await()
    }

    suspend fun openPayment(activity: Activity, order: CashfreePaymentOrder): CheckoutOutcome {
        val deferred = CompletableDeferred<CheckoutOutcome>()
        val settled = AtomicBoolean(false)
        fun finish(outcome: CheckoutOutcome) {
            if (settled.compareAndSet(false, true)) deferred.complete(outcome)
        }
        try {
            val service = CFPaymentGatewayService.getInstance()
            service.setCheckoutCallback(object : CFCheckoutResponseCallback {
                override fun onPaymentVerify(orderID: String) {
                    finish(CheckoutOutcome.Authorised)
                }

                override fun onPaymentFailure(cfErrorResponse: CFErrorResponse, orderID: String) {
                    finish(if (isCancel(cfErrorResponse)) CheckoutOutcome.Dismissed else CheckoutOutcome.Failed)
                }
            })
            val env = if (order.environment.equals("PRODUCTION", ignoreCase = true)) {
                CFSession.Environment.PRODUCTION
            } else {
                CFSession.Environment.SANDBOX
            }
            val session = CFSession.CFSessionBuilder()
                .setEnvironment(env)
                .setPaymentSessionID(order.paymentSessionId)
                .setOrderId(order.orderId)
                .build()
            val payment = CFWebCheckoutPayment.CFWebCheckoutPaymentBuilder()
                .setSession(session)
                .build()
            activity.runOnUiThread {
                runCatching { service.doPayment(activity, payment) }
                    .onFailure { finish(CheckoutOutcome.Failed) }
            }
        } catch (_: CFException) {
            finish(CheckoutOutcome.Failed)
        } catch (_: Throwable) {
            finish(CheckoutOutcome.Failed)
        }
        return deferred.await()
    }
}
