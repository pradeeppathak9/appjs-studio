/** App settings, one tab per kind of setting (`?tab=`): sign-in, plans, payments, Google Play, AI providers.
 * Each tab saves on its own (PATCH), so saving one never overwrites another. Every tab stays mounted,
 * so switching keeps what was typed; a dot marks tabs with unsaved changes. */
import {
  Alert,
  Badge,
  Box,
  Button,
  Group,
  List,
  NumberInput,
  PasswordInput,
  SegmentedControl,
  Skeleton,
  Stack,
  Switch,
  Tabs,
  Text,
  Textarea,
  TextInput,
  Title,
} from "@mantine/core";
import { useForm } from "@mantine/form";
import { useMediaQuery } from "@mantine/hooks";
import { notifications } from "@mantine/notifications";
import {
  IconArrowLeft,
  IconBrandGooglePlay,
  IconCoins,
  IconCreditCard,
  IconDeviceFloppy,
  IconKey,
  IconLogin,
  IconUsers,
} from "@tabler/icons-react";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { useCallback, useEffect, useState, type ReactNode } from "react";
import { Link, useParams, useSearchParams } from "react-router";
import { errorMessage } from "../../api/client";
import {
  keys,
  patchApp,
  testGooglePlay,
  testPayments,
  useAdminApp,
  usePlans,
  useProviders,
} from "../../api/queries";
import type { AppDetail } from "../../api/types";
import { CopyBlock } from "../../components/common";
import { AppAvatar, Section, StatusDot } from "../../components/ui";
import { UnsavedGuard } from "../../components/UnsavedGuard";
import {
  appValues,
  autorevWebhookUrl,
  googlePlayBody,
  googlePlayNotificationUrl,
  newRtdnToken,
  paymentBody,
  signInBody,
  subscribePromptBody,
  type AppFormValues,
} from "../../lib/appForm";
import { fieldErrors } from "../../lib/formErrors";
import { Plans } from "./AppEndUsers";

type SectionProps = { app: AppDetail; onDirty: (dirty: boolean) => void };

/** Tells the page whether a tab has unsaved changes. */
function useReportDirty(dirty: boolean, onDirty: (dirty: boolean) => void) {
  useEffect(() => onDirty(dirty), [dirty, onDirty]);
}

/** A form over the app's settings that saves `body(values)` with PATCH. */
function useSectionForm(
  { app, onDirty }: SectionProps,
  body: (v: AppFormValues) => object,
  saved: string,
  onSaved?: (v: AppFormValues) => void,
) {
  const qc = useQueryClient();
  const form = useForm<AppFormValues>({ initialValues: appValues(app) });
  const save = useMutation({
    meta: { quiet: true },
    mutationFn: (v: AppFormValues) => patchApp(app.id, body(v)),
    onSuccess: (a, sent) => {
      qc.setQueryData(keys.adminApp(a.id), a);
      qc.invalidateQueries({ queryKey: keys.admin });
      // Also blanks the write-only secrets: they are saved, and would otherwise count as unsaved.
      form.setValues(appValues(a));
      form.resetDirty(appValues(a));
      onSaved?.(sent);
      notifications.show({ color: "green", message: saved });
    },
    onError: (e) =>
      form.setErrors(fieldErrors(e, (p) => p in form.values).errors),
  });
  useReportDirty(form.isDirty(), onDirty);
  const rest = fieldErrors(save.error, (p) => p in form.values).rest;
  const problem =
    save.error && (rest.length || !Object.keys(form.errors).length)
      ? rest.join("; ") || errorMessage(save.error)
      : null;
  return { form, save, problem };
}

function SaveRow({
  dirty,
  loading,
  problem,
}: {
  dirty: boolean;
  loading: boolean;
  problem: string | null;
}) {
  return (
    <Stack gap="xs">
      {problem && <Alert color="red">{problem}</Alert>}
      <Group>
        <Button
          type="submit"
          loading={loading}
          disabled={!dirty}
          leftSection={<IconDeviceFloppy size={16} />}
        >
          Save
        </Button>
      </Group>
    </Stack>
  );
}

type SectionForm = ReturnType<typeof useSectionForm>["form"];

/** Which service sends and checks the phone codes, and its credentials. */
function PhoneProvider({ app, form }: { app: AppDetail; form: SectionForm }) {
  const qc = useQueryClient();
  const v = form.values;
  const removeKey = useMutation({
    mutationFn: () => patchApp(app.id, { msg91_auth_key: null }),
    onSuccess: (a) => {
      qc.setQueryData(keys.adminApp(a.id), a);
      notifications.show({ color: "green", message: "MSG91 auth key removed" });
    },
  });
  const hasKey = app.msg91_auth_key_set || !!v.msg91_auth_key.trim();
  const hasTemplate = !!v.msg91_template_id.trim();
  return (
    <Stack gap="sm" pl="xl" data-testid="phone-provider">
      <div>
        <Text size="sm" fw={500} mb={4}>
          Codes sent by
        </Text>
        <SegmentedControl
          data={[
            { value: "msg91", label: "MSG91" },
            { value: "firebase", label: "Firebase" },
          ]}
          {...form.getInputProps("phone_provider")}
        />
        <Text size="xs" c="dimmed" mt={4}>
          {v.phone_provider === "msg91"
            ? "Our server texts the code through MSG91 and checks it."
            : "The app verifies the number with Firebase Authentication; our server checks Firebase's sign-in token."}
        </Text>
      </div>

      {v.phone_provider === "msg91" && (
        <>
          {!app.secrets_key_set && (
            <Alert color="yellow">
              The server can't store credentials yet: set{" "}
              <code>SECRETS_KEY</code> (any long random string) in its
              environment and restart it.
            </Alert>
          )}
          <PasswordInput
            label={
              <Group gap={6} component="span">
                MSG91 auth key
                {app.msg91_auth_key_set && (
                  <Badge size="xs" color="green" variant="light">
                    saved
                  </Badge>
                )}
              </Group>
            }
            description="MSG91 → API → Auth Key. Stored encrypted; it can be replaced, never shown again."
            placeholder={
              app.msg91_auth_key_set
                ? "Saved · type a new key to replace it"
                : "Not set"
            }
            disabled={!app.secrets_key_set}
            autoComplete="new-password"
            {...form.getInputProps("msg91_auth_key")}
          />
          {app.msg91_auth_key_set && (
            <Group>
              <Button
                variant="subtle"
                color="red"
                size="compact-sm"
                loading={removeKey.isPending}
                onClick={() => removeKey.mutate()}
              >
                Remove saved key
              </Button>
            </Group>
          )}
          <Group grow align="flex-start">
            <TextInput
              label="Template ID"
              description="A DLT-approved OTP template (MSG91 → OTP / Flow)."
              placeholder="6650ab12cd34ef56"
              {...form.getInputProps("msg91_template_id")}
            />
            <TextInput
              label="Code variable"
              description="Where the code goes in the template, without the ##."
              placeholder="otp"
              {...form.getInputProps("msg91_otp_var")}
            />
          </Group>
          {hasKey !== hasTemplate ? (
            <Alert color="yellow">
              Add both the auth key and the template ID. Until then, codes go
              through the server's own SMS settings.
            </Alert>
          ) : (
            !hasKey && (
              <Alert color="gray" variant="light">
                No MSG91 account of this app's own: codes go through the
                server's SMS settings (<code>SMS_PROVIDER</code>), which in
                development only writes them to the API log.
              </Alert>
            )
          )}
        </>
      )}

      {v.phone_provider === "firebase" && (
        <>
          <TextInput
            label="Firebase project ID"
            description="Firebase console → Project settings → General → Project ID."
            placeholder="my-app-1a2b3"
            {...form.getInputProps("firebase_project_id")}
          />
          {!v.firebase_project_id.trim() && (
            <Alert color="yellow">
              Add the project ID: without it every phone sign-in is refused.
            </Alert>
          )}
          <Alert color="gray" variant="light" title="In the Firebase console">
            <List size="sm" spacing={2}>
              <List.Item>
                Authentication → Sign-in method → turn on Phone (needs the Blaze
                plan).
              </List.Item>
              <List.Item>
                Add the Android app with its package name and the SHA-1 and
                SHA-256 of the debug and release signing keys; put its{" "}
                <code>google-services.json</code> in the app.
              </List.Item>
              <List.Item>
                Test numbers for store review go under Phone → Phone numbers for
                testing.
              </List.Item>
            </List>
            <Text size="xs" c="dimmed" mt={6}>
              No secret is needed here: sign-in tokens are checked against
              Firebase's public keys.
            </Text>
          </Alert>
        </>
      )}
    </Stack>
  );
}

function SignInSettings(props: SectionProps) {
  const { app } = props;
  const { form, save, problem } = useSectionForm(
    props,
    signInBody,
    "Sign-in settings saved",
  );
  const v = form.values;
  return (
    <Section
      title="Sign-in"
      icon={<IconLogin size={18} />}
      description="How the app's users sign in. Turn on one method or both."
      testId="sign-in-settings"
    >
      <form onSubmit={form.onSubmit((x) => save.mutate(x))}>
        <Stack>
          <Switch
            label="Mobile number"
            description="A 6-digit code by SMS."
            {...form.getInputProps("auth_phone_enabled", { type: "checkbox" })}
          />
          {v.auth_phone_enabled && <PhoneProvider app={app} form={form} />}
          <Switch
            label="Google"
            description="Sign in with the Google account on the phone."
            {...form.getInputProps("auth_google_enabled", { type: "checkbox" })}
          />
          {v.auth_google_enabled && (
            <Textarea
              label="Google OAuth Web client ids"
              description="One per line, from Google Cloud Console (type: Web application). The app requests ID tokens for the first one."
              placeholder="1234-abc.apps.googleusercontent.com"
              autosize
              minRows={1}
              {...form.getInputProps("google_client_ids")}
            />
          )}
          {v.auth_google_enabled && !v.google_client_ids.trim() && (
            <Alert color="yellow">
              Add a Web client id: without one the app can't offer Google
              sign-in.
            </Alert>
          )}
          <Switch
            label="Require sign-in"
            description="Styles, runs and results need a signed-in user; each run costs the style's credits."
            {...form.getInputProps("require_login", { type: "checkbox" })}
          />
          {v.require_login &&
            !v.auth_google_enabled &&
            !v.auth_phone_enabled && (
              <Alert color="yellow">
                Sign-in is required but no method is on: nobody can use the app.
              </Alert>
            )}
          <NumberInput
            label="Credits on sign-up"
            description="Given once, when an account is created."
            min={0}
            allowDecimal={false}
            w={220}
            {...form.getInputProps("signup_credits")}
          />
          <SaveRow
            dirty={form.isDirty()}
            loading={save.isPending}
            problem={problem}
          />
        </Stack>
      </form>
    </Section>
  );
}

const PROVIDERS: { value: AppFormValues["payment_provider"]; label: string }[] =
  [
    { value: "none", label: "None" },
    { value: "razorpay", label: "Razorpay" },
    { value: "cashfree", label: "Cashfree" },
    { value: "phonepe", label: "PhonePe" },
  ];

function PaymentSettings(props: SectionProps) {
  const { app } = props;
  const { form, save, problem } = useSectionForm(
    props,
    paymentBody,
    "Payment settings saved",
  );
  const v = form.values;
  const connected = !!app.autorev_app_id && app.autorev_api_key_set;
  const test = useMutation({ mutationFn: () => testPayments(app.id) });
  const hookUrl = autorevWebhookUrl(window.location.origin);
  return (
    <Section
      title="Payments"
      icon={<IconCreditCard size={18} />}
      description="The gateway the app's subscriptions are paid through. autorev runs it: the gateway's keys and test or live mode are set there."
      testId="payment-settings"
      actions={
        app.payment_provider !== "none" && (
          <Badge color={connected ? "green" : "yellow"} variant="light">
            {connected ? "autorev connected" : "not connected"}
          </Badge>
        )
      }
    >
      <form onSubmit={form.onSubmit((x) => save.mutate(x))}>
        <Stack>
          <div>
            <Text size="sm" fw={500} mb={4}>
              Gateway
            </Text>
            <SegmentedControl
              fullWidth
              data={PROVIDERS}
              {...form.getInputProps("payment_provider")}
            />
            {v.payment_provider === "phonepe" && (
              <Text size="xs" c="yellow.8" mt={4}>
                Checkout in the apps is built for Razorpay so far; PhonePe
                needs that step before users can pay.
              </Text>
            )}
          </div>
          {v.payment_provider !== "none" && (
            <>
              <TextInput
                label="autorev App ID"
                description="autorev → the app → Settings. Switch the same gateway on there and save its keys."
                placeholder="3f9c2a7be1d84c55…"
                {...form.getInputProps("autorev_app_id")}
              />
              <PasswordInput
                label={
                  <Group gap={6} component="span">
                    autorev API key
                    {app.autorev_api_key_set && (
                      <Badge size="xs" color="green" variant="light">
                        saved
                      </Badge>
                    )}
                  </Group>
                }
                description="autorev → the app → Settings → API key. Stored encrypted; it can be replaced, never shown again."
                placeholder={
                  app.autorev_api_key_set
                    ? "Saved · type a new key to replace it"
                    : "Not set"
                }
                disabled={!app.secrets_key_set}
                autoComplete="new-password"
                {...form.getInputProps("autorev_api_key")}
              />
              <PasswordInput
                label={
                  <Group gap={6} component="span">
                    autorev webhook signing secret
                    {app.autorev_webhook_secret_set && (
                      <Badge size="xs" color="green" variant="light">
                        saved
                      </Badge>
                    )}
                  </Group>
                }
                description={`autorev → the app → Settings → Webhooks: set the URL to ${hookUrl}, then copy its signing secret here. Without it, payments still activate when the app checks the order, but renewals and stops aren't heard.`}
                placeholder={
                  app.autorev_webhook_secret_set
                    ? "Saved · type a new secret to replace it"
                    : "Not set"
                }
                disabled={!app.secrets_key_set}
                autoComplete="new-password"
                {...form.getInputProps("autorev_webhook_secret")}
              />
              {!app.secrets_key_set && (
                <Alert color="yellow">
                  Set SECRETS_KEY on the server to store the autorev key.
                </Alert>
              )}
              <Group gap="sm" align="center">
                <Button
                  variant="light"
                  size="compact-sm"
                  disabled={!connected || form.isDirty()}
                  loading={test.isPending}
                  onClick={() => test.mutate()}
                  data-testid="test-payments"
                >
                  Test connection
                </Button>
                {test.data && (
                  <Text
                    size="sm"
                    c={test.data.ok ? "green" : "red"}
                    data-testid="test-payments-result"
                  >
                    {test.data.detail}
                  </Text>
                )}
                {test.error && (
                  <Text size="sm" c="red">
                    {errorMessage(test.error)}
                  </Text>
                )}
              </Group>
            </>
          )}
          {(v.payment_provider === "razorpay" || v.payment_provider === "cashfree") && (
            <div data-testid="topup-settings">
              <Text size="sm" fw={500}>
                Coin top-ups
              </Text>
              <Text size="xs" c="dimmed" mb="xs">
                Anyone signed in can buy more credits, which the app calls coins, with a one-time payment. 0 coins per step turns it off.
              </Text>
              <Group align="flex-start" grow>
                <NumberInput
                  label="Coins per step"
                  min={0}
                  allowDecimal={false}
                  {...form.getInputProps("topup_step")}
                />
                <NumberInput
                  label="Most at once"
                  min={0}
                  allowDecimal={false}
                  {...form.getInputProps("topup_max")}
                />
                <NumberInput
                  label="Price per coin (₹)"
                  min={0.01}
                  decimalScale={2}
                  {...form.getInputProps("topup_price")}
                />
              </Group>
            </div>
          )}
          <Alert color="gray" variant="light">
            {v.payment_provider === "none"
              ? "No gateway: the app shows plans but can't take payments. Give plans to users by hand under Users."
              : connected
                ? "Users can subscribe from the app. Each payment starts or renews their plan and grants its monthly credits."
                : "Save the autorev App ID and API key to let users subscribe from the app."}
          </Alert>
          <SaveRow
            dirty={form.isDirty()}
            loading={save.isPending}
            problem={problem}
          />
        </Stack>
      </form>
    </Section>
  );
}

/** When the app opens its Subscribe screen by itself. */
function SubscribePromptSettings(props: SectionProps) {
  const { form, save, problem } = useSectionForm(
    props,
    subscribePromptBody,
    "Subscribe screen settings saved",
  );
  return (
    <Section
      title="Subscribe screen"
      icon={<IconCreditCard size={18} />}
      description="When the app opens its Subscribe screen by itself. Only people without a plan see it, and they can close it. Applies without an app update."
      testId="subscribe-prompt"
    >
      <form onSubmit={form.onSubmit((x) => save.mutate(x))}>
        <Stack>
          <Switch
            label="Right after sign-in"
            {...form.getInputProps("subscribe_after_login", { type: "checkbox" })}
          />
          <Switch
            label="Each time the app is opened"
            description="On launch, and on coming back to the app's main page."
            {...form.getInputProps("subscribe_on_open", { type: "checkbox" })}
          />
          {form.values.subscribe_on_open && (
            <NumberInput
              label="Coming back counts after (minutes)"
              description="0: every time. A launch always counts."
              min={0}
              max={10080}
              allowDecimal={false}
              w={280}
              {...form.getInputProps("subscribe_reopen_minutes")}
            />
          )}
          <SaveRow
            dirty={form.isDirty()}
            loading={save.isPending}
            problem={problem}
          />
        </Stack>
      </form>
    </Section>
  );
}

function GooglePlaySettings(props: SectionProps) {
  const { app } = props;
  const [savedToken, setSavedToken] = useState("");
  const { form, save, problem } = useSectionForm(
    props,
    googlePlayBody,
    "Google Play settings saved",
    (sent) => {
      const token = sent.google_play_rtdn_token.trim();
      if (token) setSavedToken(token);
    },
  );
  const v = form.values;
  const connected =
    app.google_play_enabled &&
    !!app.google_play_package &&
    !!app.google_play_service_account_email;
  const test = useMutation({ mutationFn: () => testGooglePlay(app.id) });
  const typedToken = v.google_play_rtdn_token.trim();
  return (
    <Section
      title="Google Play"
      icon={<IconBrandGooglePlay size={18} />}
      description="The Android app sells plans as Play subscriptions (each plan names its Play product and base plan). In India Play also offers Razorpay on its billing choice screen; those payments are reported to Google."
      testId="google-play-settings"
      actions={
        app.google_play_enabled && (
          <Badge color={connected ? "green" : "yellow"} variant="light">
            {connected ? "on" : "incomplete"}
          </Badge>
        )
      }
    >
      <form onSubmit={form.onSubmit((x) => save.mutate(x))}>
        <Stack>
          <Switch
            label="Sell plans through Google Play Billing"
            description="Turn on once the Play subscriptions exist and the plans name them."
            {...form.getInputProps("google_play_enabled", { type: "checkbox" })}
          />
          <TextInput
            label="Package name"
            placeholder="com.appjs.restyle"
            {...form.getInputProps("google_play_package")}
          />
          <Textarea
            label={
              <Group gap={6} component="span">
                Service account JSON key
                {app.google_play_service_account_email && (
                  <Badge size="xs" color="green" variant="light">
                    {app.google_play_service_account_email}
                  </Badge>
                )}
              </Group>
            }
            description="Google Cloud → IAM → Service accounts → Keys. In Play Console → Users and permissions, give its email View financial data and Manage orders and subscriptions. Stored encrypted; never shown again."
            placeholder={
              app.google_play_service_account_email
                ? "Saved · paste a new key to replace it"
                : '{"type": "service_account", …}'
            }
            autosize
            minRows={2}
            maxRows={6}
            disabled={!app.secrets_key_set}
            {...form.getInputProps("google_play_service_account")}
          />
          <div>
            <Group gap={6} mb={4}>
              <Text size="sm" fw={500}>
                Notifications token
              </Text>
              {app.google_play_rtdn_token_set && (
                <Badge size="xs" color="green" variant="light">
                  saved
                </Badge>
              )}
            </Group>
            <Text size="xs" c="dimmed" mb="xs">
              Play's real-time notifications (renewals, cancellations, refunds)
              arrive at a URL carrying this token.
            </Text>
            {typedToken ? (
              <Alert
                color="yellow"
                title="Not saved yet"
                data-testid="rtdn-unsaved"
              >
                <Stack gap="xs" align="flex-start">
                  <Text size="sm">
                    Save the token first. Its URL for the Pub/Sub push
                    subscription appears here once it works.
                    {app.google_play_rtdn_token_set &&
                      " The current URL stops working when you save."}
                  </Text>
                  <Group gap="xs">
                    <Button type="submit" size="xs" loading={save.isPending}>
                      Save now
                    </Button>
                    <Button
                      size="xs"
                      variant="subtle"
                      color="gray"
                      onClick={() =>
                        form.setFieldValue("google_play_rtdn_token", "")
                      }
                    >
                      Discard
                    </Button>
                  </Group>
                </Stack>
              </Alert>
            ) : (
              <Button
                variant="light"
                size="compact-sm"
                disabled={!app.secrets_key_set}
                onClick={() =>
                  form.setFieldValue("google_play_rtdn_token", newRtdnToken())
                }
              >
                {app.google_play_rtdn_token_set ? "Replace" : "Generate"}
              </Button>
            )}
            {savedToken && !typedToken && (
              <Alert
                color="green"
                title="Saved. Copy this URL now"
                mt="sm"
                data-testid="rtdn-saved"
              >
                <Stack gap="xs">
                  <Text size="sm">
                    Point the Pub/Sub push subscription for Play's notifications
                    at it. It can't be shown again after you leave this page.
                  </Text>
                  <CopyBlock
                    value={googlePlayNotificationUrl(
                      window.location.origin,
                      savedToken,
                    )}
                    testId="rtdn-url"
                  />
                </Stack>
              </Alert>
            )}
            {form.errors.google_play_rtdn_token && (
              <Text size="xs" c="red">
                {form.errors.google_play_rtdn_token}
              </Text>
            )}
          </div>
          {!app.secrets_key_set && (
            <Alert color="yellow">
              Set SECRETS_KEY on the server to store the service account key.
            </Alert>
          )}
          <Group gap="sm" align="center">
            <Button
              variant="light"
              size="compact-sm"
              disabled={!connected || form.isDirty()}
              loading={test.isPending}
              onClick={() => test.mutate()}
              data-testid="test-google-play"
            >
              Test connection
            </Button>
            {test.data && (
              <Text size="sm" c={test.data.ok ? "green" : "red"}>
                {test.data.detail}
              </Text>
            )}
            {test.error && (
              <Text size="sm" c="red">
                {errorMessage(test.error)}
              </Text>
            )}
          </Group>
          <SaveRow
            dirty={form.isDirty()}
            loading={save.isPending}
            problem={problem}
          />
        </Stack>
      </form>
    </Section>
  );
}

const PROVIDER_KEYS = [
  { name: "gemini", field: "gemini_api_key", label: "Google Gemini", where: "Google AI Studio → Get API key" },
  { name: "openai", field: "openai_api_key", label: "OpenAI", where: "platform.openai.com → API keys" },
  { name: "fal", field: "fal_api_key", label: "fal.ai", where: "fal.ai → Dashboard → Keys" },
  { name: "openrouter", field: "openrouter_api_key", label: "OpenRouter", where: "openrouter.ai → Keys" },
] as const;
type KeyField = (typeof PROVIDER_KEYS)[number]["field"];

/** The app's own AI provider keys: its generations are billed to these accounts. A provider without
 * one uses the server's key from .env, if the server has one. */
function ProviderKeys({ app, onDirty }: SectionProps) {
  const qc = useQueryClient();
  const server = useProviders();
  const serverHas = new Set((server.data ?? []).map((p) => p.name));
  const saved = app.provider_keys_set ?? {};
  const form = useForm<Record<KeyField, string>>({
    initialValues: { gemini_api_key: "", openai_api_key: "", fal_api_key: "", openrouter_api_key: "" },
  });
  const done = (a: AppDetail, message: string) => {
    qc.setQueryData(keys.adminApp(a.id), a);
    qc.invalidateQueries({ queryKey: keys.admin });
    qc.invalidateQueries({ queryKey: keys.appProviders(a.id) });
    notifications.show({ color: "green", message });
  };
  const save = useMutation({
    meta: { quiet: true },
    mutationFn: (v: Record<KeyField, string>) =>
      patchApp(app.id, Object.fromEntries(Object.entries(v).filter(([, x]) => x.trim()).map(([k, x]) => [k, x.trim()]))),
    onSuccess: (a) => {
      form.reset();
      done(a, "Provider keys saved");
    },
    onError: (e) => form.setErrors(fieldErrors(e, (p) => p in form.values).errors),
  });
  const remove = useMutation({
    mutationFn: (field: KeyField) => patchApp(app.id, { [field]: null }),
    onSuccess: (a) => done(a, "Key removed: the app uses the server's key again"),
  });
  const typed = Object.values(form.values).some((x) => x.trim());
  useReportDirty(typed, onDirty);
  const problem = save.error && !Object.keys(form.errors).length ? errorMessage(save.error) : null;

  return (
    <Section
      title="Provider API keys"
      icon={<IconKey size={18} />}
      description="This app's own AI provider accounts. Its generations run on (and are billed to) these keys; a provider without one uses the server's key."
      testId="provider-keys"
    >
      <form onSubmit={form.onSubmit((v) => save.mutate(v))}>
        <Stack gap="md">
          {!app.secrets_key_set && (
            <Alert color="yellow">
              The server can't store credentials yet: set <code>SECRETS_KEY</code> (any long random string) in its
              environment and restart it.
            </Alert>
          )}
          {PROVIDER_KEYS.map((p) => {
            const own = !!saved[p.name];
            const status = own
              ? { color: "green", text: "app's own key" }
              : serverHas.has(p.name)
                ? { color: "gray", text: "server key" }
                : { color: "red", text: "not available" };
            return (
              <div key={p.name} data-provider={p.name}>
                <PasswordInput
                  label={
                    <Group gap={6} component="span">
                      {p.label}
                      <Badge size="xs" variant="light" color={status.color} data-testid={`key-status-${p.name}`}>
                        {status.text}
                      </Badge>
                    </Group>
                  }
                  description={`${p.where}. Stored encrypted; it can be replaced, never shown again.`}
                  placeholder={own ? "Saved · type a new key to replace it" : "Not set"}
                  disabled={!app.secrets_key_set}
                  autoComplete="new-password"
                  {...form.getInputProps(p.field)}
                />
                {own && (
                  <Button
                    variant="subtle"
                    color="red"
                    size="compact-xs"
                    mt={4}
                    loading={remove.isPending && remove.variables === p.field}
                    onClick={() =>
                      window.confirm(`Remove the app's ${p.label} key? Its jobs go back to the server's key.`) &&
                      remove.mutate(p.field)
                    }
                  >
                    Remove saved key
                  </Button>
                )}
              </div>
            );
          })}
          {problem && <Alert color="red">{problem}</Alert>}
          <Group>
            <Button
              type="submit"
              loading={save.isPending}
              disabled={!typed || !app.secrets_key_set}
              leftSection={<IconDeviceFloppy size={16} />}
            >
              Save keys
            </Button>
          </Group>
        </Stack>
      </form>
    </Section>
  );
}

const TABS = ["sign-in", "plans", "payments", "google-play", "ai-providers"] as const;
type Tab = (typeof TABS)[number];
const isTab = (x: string | null): x is Tab => TABS.includes(x as Tab);

/** Each tab's label, icon and current state in a few words. */
function useTabInfo(
  app: AppDetail,
): Record<Tab, { label: string; icon: ReactNode; state: string }> {
  const plans = usePlans(app.id);
  const offered = plans.data?.filter((p) => p.status === "active").length;
  const signIn = [
    app.auth_phone_enabled && "Phone",
    app.auth_google_enabled && "Google",
  ].filter(Boolean);
  const gateway = PROVIDERS.find((p) => p.value === app.payment_provider);
  const ownKeys = Object.values(app.provider_keys_set ?? {}).filter(Boolean).length;
  return {
    "sign-in": {
      label: "Sign-in",
      icon: <IconLogin size={18} stroke={1.6} />,
      state: signIn.join(" and ") || "Off",
    },
    plans: {
      label: "Plans",
      icon: <IconCoins size={18} stroke={1.6} />,
      state: offered === undefined ? "…" : offered ? `${offered} offered` : "None offered",
    },
    payments: {
      label: "Payments",
      icon: <IconCreditCard size={18} stroke={1.6} />,
      state:
        app.payment_provider === "none"
          ? "No gateway"
          : `${gateway?.label}${app.autorev_app_id && app.autorev_api_key_set ? "" : ", not connected"}`,
    },
    "google-play": {
      label: "Google Play",
      icon: <IconBrandGooglePlay size={18} stroke={1.6} />,
      state: !app.google_play_enabled
        ? "Off"
        : app.google_play_package && app.google_play_service_account_email
          ? "On"
          : "Incomplete",
    },
    "ai-providers": {
      label: "AI providers",
      icon: <IconKey size={18} stroke={1.6} />,
      state: ownKeys ? `${ownKeys} own ${ownKeys === 1 ? "key" : "keys"}` : "Server keys",
    },
  };
}

function SettingsTabs({ app }: { app: AppDetail }) {
  const [params, setParams] = useSearchParams();
  const wanted = params.get("tab");
  const tab: Tab = isTab(wanted) ? wanted : "sign-in";
  const info = useTabInfo(app);
  // Beside the content when there is room, else a row above it that scrolls sideways.
  const wide = useMediaQuery("(min-width: 75em)", true, { getInitialValueInEffect: false });
  const [dirty, setDirty] = useState<Partial<Record<Tab, boolean>>>({});
  const report = useCallback(
    (t: Tab, d: boolean) => setDirty((x) => (!!x[t] === d ? x : { ...x, [t]: d })),
    [],
  );
  const onSignIn = useCallback((d: boolean) => report("sign-in", d), [report]);
  const onPlans = useCallback((d: boolean) => report("plans", d), [report]);
  const onPayments = useCallback((d: boolean) => report("payments", d), [report]);
  const onGooglePlay = useCallback((d: boolean) => report("google-play", d), [report]);
  const onAiProviders = useCallback((d: boolean) => report("ai-providers", d), [report]);

  // On a narrow screen the open tab may be off to the side of the row.
  useEffect(() => {
    if (!wide) document.getElementById(`settings-tab-${tab}`)?.scrollIntoView({ block: "nearest", inline: "center" });
  }, [tab, wide]);

  return (
    <>
      <UnsavedGuard where={TABS.filter((t) => dirty[t]).map((t) => info[t].label)} />
      <Tabs
        value={tab}
        onChange={(t) => t && setParams({ tab: t }, { replace: true })}
        orientation={wide ? "vertical" : "horizontal"}
        variant="pills"
        id="settings"
        className="settings-tabs"
      >
        <Tabs.List aria-label="App settings">
          {TABS.map((t) => (
            <Tabs.Tab
              key={t}
              value={t}
              leftSection={info[t].icon}
              rightSection={dirty[t] ? <StatusDot color="yellow" label="Unsaved changes" /> : undefined}
            >
              {info[t].label}
              {wide && (
                <Text size="xs" c="dimmed" data-testid={`tab-state-${t}`}>
                  {info[t].state}
                </Text>
              )}
            </Tabs.Tab>
          ))}
        </Tabs.List>
        <Box className="settings-panels">
          <Tabs.Panel value="sign-in">
            <SignInSettings app={app} onDirty={onSignIn} />
          </Tabs.Panel>
          <Tabs.Panel value="plans">
            <Stack>
              <Plans app={app} />
              <SubscribePromptSettings app={app} onDirty={onPlans} />
            </Stack>
          </Tabs.Panel>
          <Tabs.Panel value="payments">
            <PaymentSettings app={app} onDirty={onPayments} />
          </Tabs.Panel>
          <Tabs.Panel value="google-play">
            <GooglePlaySettings app={app} onDirty={onGooglePlay} />
          </Tabs.Panel>
          <Tabs.Panel value="ai-providers">
            <ProviderKeys app={app} onDirty={onAiProviders} />
          </Tabs.Panel>
        </Box>
      </Tabs>
    </>
  );
}

/** Admin → Apps → the app → App settings, and the app dashboard's Settings tab (`inApp`, admins only). */
export function AdminAppSettingsPage({ inApp = false }: { inApp?: boolean }) {
  const { appId } = useParams();
  const app = useAdminApp(appId!);
  if (app.error) return <Alert color="red">{errorMessage(app.error)}</Alert>;
  if (!app.data)
    return (
      <Stack>
        <Skeleton height={40} width={320} />
        <Skeleton height={300} />
      </Stack>
    );
  const a = app.data;
  return (
    <Stack>
      {!inApp && (
        <Button
          component={Link}
          to={`/admin/apps/${a.id}`}
          variant="subtle"
          size="compact-sm"
          leftSection={<IconArrowLeft size={14} />}
          w="fit-content"
        >
          {a.name}
        </Button>
      )}
      <Group justify="space-between" wrap="wrap">
        {inApp ? (
          <Title order={3} fz={20}>
            App settings
          </Title>
        ) : (
          <Group gap="md" wrap="nowrap">
            <AppAvatar name={a.name} slug={a.slug} size={44} />
            <div>
              <Title order={3} fz={20}>
                App settings
              </Title>
              <Text c="dimmed" size="sm">
                {a.name} · {a.slug}
              </Text>
            </div>
          </Group>
        )}
        {inApp && (
          <Button
            component={Link}
            to={`/admin/apps/${a.id}`}
            variant="default"
            leftSection={<IconUsers size={16} />}
            data-testid="app-admin-link"
          >
            Members, keys and users
          </Button>
        )}
      </Group>
      <SettingsTabs key={a.id} app={a} />
    </Stack>
  );
}
