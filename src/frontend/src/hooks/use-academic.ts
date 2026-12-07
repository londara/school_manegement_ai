// req: API-CAL-01, API-CUR-01, API-REF-02/03 — national data that changes rarely (cached 1 h in the browser).
"use client";
import { useQuery } from "@tanstack/react-query";
import { api } from "@/lib/api";
import type { AcademicYear, Grade, Subject, Track, YearCalendar } from "@/lib/types";

const HOUR = 60 * 60 * 1000;

/** Query keys shared by screens that change this data (invalidate after saving). */
export const ACADEMIC_KEYS = {
  years: ["academic-years"] as const,
  calendar: (yearId: string) => ["year-calendar", yearId] as const,
  subjects: ["subjects"] as const,
};

/** All academic years, newest first. */
export function useYears() {
  return useQuery({
    queryKey: ACADEMIC_KEYS.years,
    queryFn: async () => (await api<{ items: AcademicYear[] }>("/api/v1/academic-years")).items,
    staleTime: HOUR,
  });
}

/** The current academic year (undefined while loading or when none is set). */
export function useCurrentYear() {
  const years = useYears();
  return { ...years, data: years.data?.find((y) => y.current) };
}

/** Semesters and assessment periods of a year. */
export function useYearCalendar(yearId: string | undefined) {
  return useQuery({
    queryKey: ACADEMIC_KEYS.calendar(yearId ?? ""),
    queryFn: async () => {
      const [semesters, periods] = await Promise.all([
        api<YearCalendar["semesters"]>(`/api/v1/academic-years/${yearId}/semesters`),
        api<YearCalendar["periods"]>(`/api/v1/academic-years/${yearId}/assessment-periods`),
      ]);
      return { semesters, periods } satisfies YearCalendar;
    },
    enabled: !!yearId,
    staleTime: HOUR,
  });
}

/** Grades 1–12. */
export function useGrades() {
  return useQuery({ queryKey: ["grades"], queryFn: () => api<Grade[]>("/api/v1/grades"), staleTime: HOUR });
}

/** Upper-secondary tracks. */
export function useTracks() {
  return useQuery({ queryKey: ["tracks"], queryFn: () => api<Track[]>("/api/v1/tracks"), staleTime: HOUR });
}

/** All subjects (active and inactive). */
export function useSubjects() {
  return useQuery({
    queryKey: ACADEMIC_KEYS.subjects,
    queryFn: async () => (await api<{ items: Subject[] }>("/api/v1/subjects")).items,
    staleTime: HOUR,
  });
}

/** Grades with tracks (EXT-003: grades 10–12). */
export const hasTracks = (gradeId: number | string | undefined) => Number(gradeId) >= 10;
