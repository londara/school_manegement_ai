// req: FR-CLS-001..004, FR-CLS-006, API-CLS-03..08, API-CLS-10/11 — one class: roster and subject teachers.
"use client";

import { useParams } from "next/navigation";
import { ClassDetailView } from "@/components/classes/class-detail";

export default function ClassPage() {
  const { id } = useParams<{ id: string }>();
  return <ClassDetailView id={id} />;
}
