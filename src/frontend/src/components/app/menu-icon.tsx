// req: FR-AUTH-008 (menu icons)
import {
  Baby, BookOpen, CalendarCheck, ChartColumn, ClipboardList, Contact, GraduationCap, House, Map, Megaphone,
  School, Shield, Users, type LucideIcon,
} from "lucide-react";
import type { MenuIcon as IconName } from "@/lib/menu";

const ICONS: Record<IconName, LucideIcon> = {
  home: House,
  calendarCheck: CalendarCheck,
  clipboard: ClipboardList,
  users: Users,
  school: School,
  graduation: GraduationCap,
  book: BookOpen,
  megaphone: Megaphone,
  chart: ChartColumn,
  shield: Shield,
  map: Map,
  child: Baby,
  staff: Contact,
};

/** The lucide icon for a menu item. */
export function MenuIcon({ name, className }: { name: IconName; className?: string }) {
  const Icon = ICONS[name];
  return <Icon className={className} />;
}
