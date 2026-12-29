import { Box } from "@mantine/core";
import type { ReactNode } from "react";

/**
 * Hosts a page that hasn't been ported from the old console yet. Those pages use --legacy-*
 * CSS custom properties from theme.ts so they follow Mantine's light and dark color schemes.
 */
export function Legacy({ children }: { children: ReactNode }) {
  return (
    <Box
      className="legacy-page"
      style={{
        color: "var(--legacy-ink)",
        fontFamily: "var(--mantine-font-family)",
      }}
    >
      {children}
    </Box>
  );
}
