/** The app dashboard's Users tab (global admins only): the app's signed-in users with search and pages,
 * and per user their credits (add or remove), subscription with its Razorpay / PhonePe link, and
 * transaction history. Same data as Admin → Apps → the app → Users. */
import { Alert, Group, Paper, Skeleton, Stack, Text, Title } from "@mantine/core";
import { errorMessage } from "../../api/client";
import { useAdminApp, useAppUsers } from "../../api/queries";
import { useCurrentApp } from "../../auth/appContext";
import { USERS_PAGE, UsersTable } from "../admin/AppEndUsers";

export function AppUsersPage() {
  const current = useCurrentApp();
  const app = useAdminApp(current.id);
  const all = useAppUsers(current.id, "", 0, USERS_PAGE); // the table's first page, so no extra request
  const total = all.data?.total;
  if (app.error) return <Alert color="red">{errorMessage(app.error)}</Alert>;
  return (
    <Stack gap="sm" data-testid="app-users-page">
      <div>
        <Group gap="xs" align="baseline">
          <Title order={3} fz={18}>
            Users
          </Title>
          {total !== undefined && (
            <Text size="sm" c="dimmed" className="tabular" data-testid="users-total">
              {total.toLocaleString("en-IN")} total
            </Text>
          )}
        </Group>
        <Text size="sm" c="dimmed">
          People signed in to {current.name}. Open one to add credits, link a Razorpay or PhonePe subscription, or
          see their transactions.
        </Text>
      </div>
      <Paper withBorder p="lg" shadow="xs">
        {app.data ? <UsersTable app={app.data} /> : <Skeleton height={240} />}
      </Paper>
    </Stack>
  );
}
