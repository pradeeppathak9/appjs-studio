import { Alert, Box, Paper, Stack, Table } from "@mantine/core";
import { IconReceipt } from "@tabler/icons-react";
import { useMemo, useState } from "react";
import { errorMessage } from "../../../api/client";
import { paths, usePagedList, useStateCounts } from "../../../api/dashboard";
import type { RazorpayTransaction } from "../../../api/types";
import { DateRangeFilter, Mono, PageTitle, Pager, StateBadge, StatePills, TableCard, Th, TwoLines } from "../../../components/data";
import { EmptyState, ListSkeleton } from "../../../components/ui";
import { useAppContext } from "../../../lib/appContext";
import { isInvalid, presetRange, rangeParams } from "../../../lib/dateRange";
import { fmtDateTime, rupeesShort } from "../../../lib/format";
import { RAZORPAY_PAYMENT_KINDS, RAZORPAY_PAYMENT_STATES } from "../../../lib/states";

export function RazorpayPaymentsPage({ gateway = "razorpay" }: { gateway?: "razorpay" | "cashfree" }) {
  const { app } = useAppContext();
  const [state, setState] = useState("");
  const [range, setRange] = useState(() => presetRange(0));
  const invalid = isInvalid(range);
  const countParams = useMemo(() => rangeParams(range), [range]);
  const filters = useMemo(() => ({ ...countParams, state: state || null }), [countParams, state]);
  const counts = useStateCounts(
    app.id,
    gateway === "cashfree" ? "cashfree-transactions" : "razorpay-transactions",
    countParams,
    !invalid,
  );
  const list = usePagedList<RazorpayTransaction>(
    gateway === "cashfree" ? paths.cashfreeTransactions(app.id) : paths.razorpayTransactions(app.id),
    filters,
  );
  const label = gateway === "cashfree" ? `Cashfree · ${app.cashfree_environment || "SANDBOX"}` : `Razorpay · ${app.razorpay_environment}`;

  return (
    <Stack gap={0}>
      <PageTitle title="Payments" description={label} />
      <Stack gap="sm" mb="md">
        <StatePills states={RAZORPAY_PAYMENT_STATES} value={state} onChange={setState} counts={counts.data} />
        <DateRangeFilter value={range} onChange={setRange} />
      </Stack>

      {list.isError ? (
        <Alert color="red">{errorMessage(list.error)}</Alert>
      ) : list.isPending ? (
        <ListSkeleton rows={8} />
      ) : list.rows.length === 0 ? (
        <Paper withBorder>
          <EmptyState icon={<IconReceipt size={30} stroke={1.5} />} title="No payments found" description="Try another state." />
        </Paper>
      ) : (
        <Box style={{ opacity: list.isPlaceholderData ? 0.6 : 1, transition: "opacity 120ms" }}>
          <TableCard minWidth={780}>
            <Table.Thead>
              <Table.Tr>
                <Th>Customer</Th>
                <Th>Type</Th>
                <Th>Amount</Th>
                <Th>State</Th>
                <Th>Date</Th>
                <Th>Razorpay ID</Th>
              </Table.Tr>
            </Table.Thead>
            <Table.Tbody>
              {list.rows.map((r) => (
                <Table.Tr key={r.id}>
                  <Table.Td>
                    <TwoLines top={r.email ?? r.phone_number} sub={r.email ? r.phone_number : null} />
                  </Table.Td>
                  <Table.Td style={{ whiteSpace: "nowrap" }}>{RAZORPAY_PAYMENT_KINDS[r.kind]}</Table.Td>
                  <Table.Td className="tabular">{rupeesShort(r.amount)}</Table.Td>
                  <Table.Td>
                    <StateBadge state={r.state} />
                  </Table.Td>
                  <Table.Td style={{ whiteSpace: "nowrap" }}>{fmtDateTime(r.created_at)}</Table.Td>
                  <Table.Td>
                    <Mono value={r.razorpay_payment_id ?? r.razorpay_order_id} />
                  </Table.Td>
                </Table.Tr>
              ))}
            </Table.Tbody>
          </TableCard>
        </Box>
      )}
      <Pager page={list.page} pageSize={list.pageSize} total={null} hasMore={list.hasMore} onChange={list.setPage} />
    </Stack>
  );
}
