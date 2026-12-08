import type { NextConfig } from "next";

// 브라우저는 항상 같은 출처의 /api/** 로 요청하고, Next.js가 Spring 백엔드로 전달한다. (ADR-003)
const backendUrl = process.env.BACKEND_URL ?? "http://localhost:8080";

const nextConfig: NextConfig = {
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
  async rewrites() {
    return [{ source: "/api/:path*", destination: `${backendUrl}/api/:path*` }];
  },
};

export default nextConfig;
