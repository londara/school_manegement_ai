// req: S1-T14, FR-AUTH-001
"use client";

import { useTranslations } from "next-intl";
import { AuthFrame } from "@/components/app/auth-frame";
import { LoginForm } from "./login-form";

export default function LoginPage() {
  const t = useTranslations("auth");
  return (
    <AuthFrame title={t("loginTitle")} description={t("loginSubtitle")}>
      <LoginForm />
    </AuthFrame>
  );
}
