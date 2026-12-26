import type { MetadataRoute } from "next";
import { siteUrl } from "@/lib/site";

/** 로그인해야 보는 화면은 검색에서 뺀다. /share는 막지 않는다: 화면의 noindex를 로봇이 읽어야 검색에 나오지 않는다 */
export default function robots(): MetadataRoute.Robots {
  return {
    rules: {
      userAgent: "*",
      allow: "/",
      disallow: ["/api/", "/admin", "/credits", "/dashboard", "/interviews", "/job-postings", "/results", "/resumes", "/settings"],
    },
    sitemap: `${siteUrl()}/sitemap.xml`,
  };
}
