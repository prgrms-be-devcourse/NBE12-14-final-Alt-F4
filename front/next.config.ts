import type { NextConfig } from "next";

const nextConfig: NextConfig = {
  /* config options here */
  experimental: {
    agentFeedback: true,
  },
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
  // livecalendar.cc로 들어오면 같은 경로의 dev.livecalendar.cc로 보낸다 (백엔드 CORS가 dev 주소만 허용해서)
  // 나중에 livecalendar.cc를 주소로 쓸 수 있게 브라우저가 기억하지 않는 임시 이동(307)으로 둔다
  async redirects() {
    return [
      {
        source: "/:path*",
        has: [{ type: "host", value: "livecalendar.cc" }],
        destination: "https://dev.livecalendar.cc/:path*",
        permanent: false,
      },
    ];
  },
};

export default nextConfig;
