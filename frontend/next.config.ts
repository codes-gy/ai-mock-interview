import type { NextConfig } from "next";

// 브라우저는 항상 같은 출처의 /api/** 로 요청하고, Next.js가 Spring 백엔드로 전달한다. (ADR-003)
const backendUrl = process.env.BACKEND_URL ?? "http://localhost:8080";

// 스크립트 출처까지 막는 CSP는 요청마다 nonce가 필요해 미리 만든 화면을 쓸 수 없으므로, 끼워 넣기와 폼 전송만 막는다
const securityHeaders = [
  { key: "X-Content-Type-Options", value: "nosniff" },
  { key: "X-Frame-Options", value: "DENY" },
  { key: "Referrer-Policy", value: "strict-origin-when-cross-origin" },
  { key: "Content-Security-Policy", value: "frame-ancestors 'none'; base-uri 'self'; form-action 'self'; object-src 'none'" },
  { key: "Permissions-Policy", value: "camera=(), geolocation=(), microphone=(self)" }, // 마이크는 음성 답변에 쓴다
];

const nextConfig: NextConfig = {
  poweredByHeader: false,
  // 로컬 실행(scripts/run-local.sh)은 .next-local에 빌드한다. E2E가 .next를 다시 빌드해도 떠 있는 로컬 서버가 깨지지 않는다
  distDir: process.env.NEXT_DIST_DIR ?? ".next",
  cacheComponents: true,
  partialPrefetching: true,
  turbopack: {
    rules: {
      "*.css": {
        loaders: ["@tailwindcss/turbopack"],
        as: "*.css",
      },
    },
  },
  async headers() {
    return [{ source: "/:path*", headers: securityHeaders }];
  },
  async rewrites() {
    return [{ source: "/api/:path*", destination: `${backendUrl}/api/:path*` }];
  },
};

export default nextConfig;
