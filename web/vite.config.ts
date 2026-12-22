import { defineConfig } from "vite";
import { svelte } from "@sveltejs/vite-plugin-svelte";
import tailwind from "@tailwindcss/vite";
import { VitePWA } from "vite-plugin-pwa";
export default defineConfig({
  plugins: [
    svelte(),
    tailwind(),
    VitePWA({
      registerType: "prompt",
      manifest: {
        name: "Nordo",
        short_name: "Nordo",
        display: "standalone",
        start_url: "/",
        theme_color: "#17685e",
        background_color: "#ffffff",
        icons: [
          ...[192, 512].map((s) => ({
            src: "/nordo-" + s + ".png",
            sizes: s + "x" + s,
            type: "image/png",
          })),
          {
            src: "/maskable.png",
            sizes: "512x512",
            type: "image/png",
            purpose: "maskable",
          },
        ],
      },
      workbox: {
        navigateFallbackDenylist: [/^\/api\//, /^\/(healthz|readyz)/],
        globPatterns: ["**/*.{html,js,css,png,svg,woff2}"],
      },
    }),
  ],
  server: { proxy: { "/api": "http://127.0.0.1:8080" } },
});
