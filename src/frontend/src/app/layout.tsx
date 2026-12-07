// req: S1-T02, NFR-USE-01 (Khmer first), NFR-USE-04 (modern UI, light / dark), NFR-COMPAT-01
import type { Metadata, Viewport } from "next";
import { Geist_Mono, Kantumruy_Pro } from "next/font/google";
import { Providers } from "@/components/app/providers";
import "./globals.css";

/** Kantumruy Pro covers Khmer and Latin script in one modern typeface. */
const kantumruy = Kantumruy_Pro({
  variable: "--font-kantumruy",
  subsets: ["khmer", "latin"],
  display: "swap",
});

const geistMono = Geist_Mono({
  variable: "--font-geist-mono",
  subsets: ["latin"],
});

export const metadata: Metadata = {
  title: { default: "School SMS", template: "%s · School SMS" },
  description: "School management system for Cambodian public schools",
  robots: { index: false, follow: false },
};

export const viewport: Viewport = {
  width: "device-width",
  initialScale: 1,
  themeColor: [
    { media: "(prefers-color-scheme: light)", color: "#ffffff" },
    { media: "(prefers-color-scheme: dark)", color: "#1c1c1c" },
  ],
};

export default function RootLayout({ children }: LayoutProps<"/">) {
  return (
    <html
      lang="km"
      suppressHydrationWarning
      className={`${kantumruy.variable} ${geistMono.variable} h-full antialiased`}
    >
      <body className="min-h-full">
        <Providers>{children}</Providers>
      </body>
    </html>
  );
}
