// req: TEST-PLAN §3 (frontend unit tests: lib + key components), coverage ≥ 80 % lines / 70 % branches on lib
import react from "@vitejs/plugin-react";
import { fileURLToPath } from "node:url";
import { defineConfig } from "vitest/config";

export default defineConfig({
  plugins: [react()],
  resolve: { alias: { "@": fileURLToPath(new URL("./src", import.meta.url)) } },
  test: {
    environment: "jsdom",
    setupFiles: ["./src/test/setup.ts"],
    include: ["src/**/*.test.{ts,tsx}"],
    css: false,
    coverage: {
      provider: "v8",
      include: ["src/lib/**", "src/hooks/**", "src/components/app/**", "src/app/login/**",
        "src/components/academic/**", "src/components/people/**", "src/components/classes/**"],
      exclude: ["src/lib/types.ts", "**/*.test.*", "**/fixtures.ts", "**/test-fixtures.ts"],
      reporter: ["text-summary", "html"],
      // TEST-PLAN §3–4: raised in Sprint 2 to the plan target (80 % lines / 70 % branches). CI fails below.
      thresholds: { lines: 80, statements: 80, branches: 70, functions: 70 },
    },
  },
});
