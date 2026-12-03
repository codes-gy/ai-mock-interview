import type { Metadata } from "next";
import { AuthForm } from "@/features/auth/AuthForm";
import { RedirectIfAuthenticated } from "@/features/auth/RequireAuth";

export const metadata: Metadata = { title: "가입 · AI 모의면접" };

export default function SignupPage() {
  return (
    <main className="flex flex-1 flex-col">
      <RedirectIfAuthenticated />
      <AuthForm mode="signup" />
    </main>
  );
}
