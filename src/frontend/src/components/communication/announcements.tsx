// req: S6-T09, FR-COM-003 (announcements by school / class / office, audience), API-COM-01..03,
//      NFR-USE-02 (confirm before removing)
"use client";

import { zodResolver } from "@hookform/resolvers/zod";
import { useInfiniteQuery, useMutation, useQueryClient } from "@tanstack/react-query";
import { LoaderCircle, Pencil, Send, Trash2 } from "lucide-react";
import { useTranslations } from "next-intl";
import { useEffect, useRef, useState } from "react";
import { Controller, useForm, useWatch } from "react-hook-form";
import { toast } from "sonner";
import { z } from "zod";
import { useClassList } from "@/components/classes/shared";
import { ConfirmButton, LoadMore } from "@/components/app/dialogs";
import { NOTIFICATIONS_KEY } from "@/components/communication/notification-bell";
import { callerSchool, SchoolPicker } from "@/components/app/role-fields";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { Checkbox } from "@/components/ui/checkbox";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";
import { Field, FieldContent, FieldDescription, FieldError, FieldGroup, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { Skeleton } from "@/components/ui/skeleton";
import { Textarea } from "@/components/ui/textarea";
import { useAppLocale, useMe } from "@/hooks/use-me";
import { api, ApiError } from "@/lib/api";
import { applyServerErrors, errorText, toastError } from "@/lib/errors";
import { formatDate } from "@/lib/khmer";
import type { Announcement, Audience, Me } from "@/lib/types";

export const AUDIENCES: Audience[] = ["ALL", "STAFF", "PARENTS", "STUDENTS"];
export type Target = "SCHOOL" | "DISTRICT" | "PROVINCE" | "NATIONAL";
const PAGE = 20;
const ALL_CLASSES = "all";

/** Query key of an announcement list ("for me" or "managed"). */
export const announcementsKey = (view: "me" | "managed") => ["announcements", view] as const;

/** Where this user may post: their own school, and their office's area (district, province, country). */
export function targetsOf(me: Me | undefined): Target[] {
  const scopes = new Set(me?.roles.map((r) => r.scopeType) ?? []);
  const out: Target[] = ["SCHOOL"];
  if (scopes.has("DISTRICT")) out.push("DISTRICT");
  if (scopes.has("PROVINCE")) out.push("PROVINCE");
  if (scopes.has("NATIONAL") || scopes.has("SYSTEM")) out.push("NATIONAL");
  return out;
}

const scopeIdOf = (me: Me | undefined, type: string) =>
  me?.roles.find((r) => r.scopeType === type && r.scopeId)?.scopeId ?? undefined;

/** One list of announcements, newest first, paged by id ("before"). */
export function useAnnouncements(view: "me" | "managed", enabled = true) {
  return useInfiniteQuery({
    queryKey: announcementsKey(view),
    queryFn: ({ pageParam }) =>
      api<Announcement[]>("/api/v1/announcements", {
        query: { view: view === "managed" ? "managed" : undefined, before: pageParam, limit: PAGE },
      }),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => (last.length === PAGE ? last[last.length - 1].id : undefined),
    enabled,
  });
}

function useAnnouncementSchema() {
  const t = useTranslations();
  const required = t("common.required");
  return z.object({
    target: z.enum(["SCHOOL", "DISTRICT", "PROVINCE", "NATIONAL"]),
    schoolId: z.string(),
    classId: z.string(),
    audience: z.enum(["ALL", "STAFF", "PARENTS", "STUDENTS"]),
    title: z.string().trim().min(1, required).max(200),
    body: z.string().trim().min(1, required).max(3800),
    sendTelegram: z.boolean(),
  }).superRefine((v, ctx) => {
    if (v.target === "SCHOOL" && !v.schoolId) ctx.addIssue({ code: "custom", path: ["schoolId"], message: required });
  });
}
type Values = z.infer<ReturnType<typeof useAnnouncementSchema>>;

/** Class picker for a school's current year; "Whole school" first. */
function ClassChoice({ schoolId, value, onChange }: { schoolId: string; value: string; onChange: (v: string) => void }) {
  const t = useTranslations("communication.announcements");
  const classes = useClassList(schoolId);
  return (
    <Field>
      <FieldLabel htmlFor="a-class">{t("class")}</FieldLabel>
      <Select value={value} onValueChange={onChange}>
        <SelectTrigger id="a-class" className="w-full"><SelectValue placeholder={t("chooseClass")} /></SelectTrigger>
        <SelectContent>
          <SelectItem value={ALL_CLASSES}>{t("allClasses")}</SelectItem>
          {classes.data?.items.map((c) => <SelectItem key={c.id} value={c.id}>{c.name}</SelectItem>)}
        </SelectContent>
      </Select>
    </Field>
  );
}

/**
 * 공지 작성·수정 대화상자. Writes a new announcement (where, who, title, message, "also on Telegram") or edits
 * one (who, title, message: the place and Telegram stay as they were; an edit is not sent again).
 */
export function AnnouncementDialog({ editing, open, onClose }: {
  editing?: Announcement;
  open: boolean;
  onClose: () => void;
}) {
  const t = useTranslations();
  const ta = useTranslations("communication.announcements");
  const client = useQueryClient();
  const { data: me } = useMe();
  const targets = targetsOf(me);
  const ownSchool = callerSchool(me);
  const schema = useAnnouncementSchema();
  const defaults: Values = {
    target: "SCHOOL",
    schoolId: ownSchool ?? "",
    classId: ALL_CLASSES,
    audience: editing?.audience ?? "ALL",
    title: editing?.title ?? "",
    body: editing?.body ?? "",
    sendTelegram: false,
  };
  const form = useForm<Values>({ resolver: zodResolver(schema), defaultValues: defaults });
  const target = useWatch({ control: form.control, name: "target" });
  const schoolId = useWatch({ control: form.control, name: "schoolId" });
  const [problem, setProblem] = useState<string>();
  const close = () => { form.reset(defaults); setProblem(undefined); onClose(); };

  const save = useMutation({
    mutationFn: (v: Values) => {
      if (editing) {
        return api<Announcement>(`/api/v1/announcements/${editing.id}`, {
          method: "PATCH",
          body: { version: editing.version, audience: v.audience, title: v.title.trim(), body: v.body.trim() },
        });
      }
      const place = v.target === "SCHOOL"
        ? v.classId !== ALL_CLASSES ? { schoolId: v.schoolId, classId: v.classId } : { schoolId: v.schoolId }
        : v.target === "DISTRICT" ? { districtId: scopeIdOf(me, "DISTRICT") }
        : v.target === "PROVINCE" ? { provinceId: scopeIdOf(me, "PROVINCE") }
        : {};
      return api<Announcement>("/api/v1/announcements", {
        method: "POST",
        body: { ...place, audience: v.audience, title: v.title.trim(), body: v.body.trim(), sendTelegram: v.sendTelegram },
      });
    },
    onSuccess: () => {
      client.invalidateQueries({ queryKey: ["announcements"] });
      client.invalidateQueries({ queryKey: NOTIFICATIONS_KEY });   // the poster is also a reader
      toast.success(editing ? t("common.saved") : ta("posted"));
      close();
    },
    onError: (e) => {
      if (e instanceof ApiError && e.errors.length > 0) applyServerErrors(e, form.setError, ["title", "body", "audience", "schoolId", "classId"], t);
      else setProblem(errorText(e, t));
      if (e instanceof ApiError && e.code === "VERSION_CONFLICT") client.invalidateQueries({ queryKey: ["announcements"] });
    },
  });
  const errors = form.formState.errors;
  const title = editing ? ta("editTitle") : ta("new");

  return (
    <Dialog open={open} onOpenChange={(o) => { if (!o) close(); }}>
      <DialogContent className="max-h-[90dvh] overflow-y-auto sm:max-w-lg">
        <DialogHeader>
          <DialogTitle>{title}</DialogTitle>
          <DialogDescription className="sr-only">{title}</DialogDescription>
        </DialogHeader>
        <form id="announcement" noValidate onSubmit={form.handleSubmit((v) => { setProblem(undefined); save.mutate(v); })}>
          <FieldGroup>
            {!editing && targets.length > 1 && (
              <Controller control={form.control} name="target" render={({ field }) => (
                <Field>
                  <FieldLabel htmlFor="a-target">{ta("target")}</FieldLabel>
                  <Select value={field.value} onValueChange={field.onChange}>
                    <SelectTrigger id="a-target" className="w-full"><SelectValue /></SelectTrigger>
                    <SelectContent>
                      {targets.map((x) => <SelectItem key={x} value={x}>{ta(`targets.${x}`)}</SelectItem>)}
                    </SelectContent>
                  </Select>
                </Field>
              )} />
            )}
            {!editing && target === "SCHOOL" && !ownSchool && (
              <Controller control={form.control} name="schoolId" render={({ field }) => (
                <Field data-invalid={!!errors.schoolId}>
                  <FieldLabel>{ta("school")}</FieldLabel>
                  <SchoolPicker value={field.value || undefined} invalid={!!errors.schoolId}
                    onChange={(id) => { field.onChange(id ?? ""); form.setValue("classId", ALL_CLASSES); }} />
                  <FieldError errors={[errors.schoolId]} />
                </Field>
              )} />
            )}
            {!editing && target === "SCHOOL" && schoolId && (
              <Controller control={form.control} name="classId" render={({ field }) => (
                <ClassChoice schoolId={schoolId} value={field.value} onChange={field.onChange} />
              )} />
            )}
            <Controller control={form.control} name="audience" render={({ field }) => (
              <Field>
                <FieldLabel htmlFor="a-audience">{ta("audience")}</FieldLabel>
                <Select value={field.value} onValueChange={field.onChange}>
                  <SelectTrigger id="a-audience" className="w-full"><SelectValue /></SelectTrigger>
                  <SelectContent>
                    {AUDIENCES.map((x) => <SelectItem key={x} value={x}>{ta(`audiences.${x}`)}</SelectItem>)}
                  </SelectContent>
                </Select>
              </Field>
            )} />
            <Field data-invalid={!!errors.title}>
              <FieldLabel htmlFor="a-title">{ta("titleField")}</FieldLabel>
              <Input id="a-title" maxLength={200} aria-invalid={!!errors.title} {...form.register("title")} />
              <FieldError errors={[errors.title]} />
            </Field>
            <Field data-invalid={!!errors.body}>
              <FieldLabel htmlFor="a-body">{ta("body")}</FieldLabel>
              <Textarea id="a-body" rows={6} maxLength={3800} aria-invalid={!!errors.body} {...form.register("body")} />
              <FieldError errors={[errors.body]} />
            </Field>
            {!editing && (
              <Controller control={form.control} name="sendTelegram" render={({ field }) => (
                <Field orientation="horizontal">
                  <Checkbox id="a-telegram" checked={field.value} onCheckedChange={(c) => field.onChange(c === true)} />
                  <FieldContent>
                    <FieldLabel htmlFor="a-telegram">{ta("sendTelegram")}</FieldLabel>
                    <FieldDescription>{ta("sendTelegramHint")}</FieldDescription>
                  </FieldContent>
                </Field>
              )} />
            )}
          </FieldGroup>
        </form>
        {problem && <p role="alert" className="text-destructive text-sm">{problem}</p>}
        <DialogFooter>
          <Button variant="outline" onClick={close}>{t("common.cancel")}</Button>
          <Button type="submit" form="announcement" disabled={save.isPending}>
            {save.isPending ? <LoaderCircle className="animate-spin" /> : !editing && <Send />}
            {editing ? t("common.save") : ta("post")}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}

/** One announcement card; with {@code onEdit}/{@code onRemove} the manager's buttons. */
export function AnnouncementCard({ item, onEdit, onRemove }: {
  item: Pick<Announcement, "id" | "title" | "body" | "createdAt"> & Partial<Announcement>;
  onEdit?: () => void;
  onRemove?: () => void;
}) {
  const t = useTranslations("communication.announcements");
  const locale = useAppLocale();
  const date = formatDate(item.createdAt, locale);
  return (
    <Card className="gap-3">
      <CardHeader className="flex flex-row items-start justify-between gap-2">
        <div className="min-w-0 space-y-1">
          <CardTitle className="leading-snug break-words">{item.title}</CardTitle>
          <div className="text-muted-foreground flex flex-wrap items-center gap-2 text-xs">
            <span>{item.createdBy ? t("byOn", { name: item.createdBy, date }) : date}</span>
            {item.audience && <Badge variant="outline">{t(`audiences.${item.audience}`)}</Badge>}
            {item.className && <Badge variant="outline">{item.className}</Badge>}
            {item.sendTelegram && <Badge variant="secondary"><Send />{t("viaTelegram")}</Badge>}
            {item.updatedAt && <span>({t("edited")})</span>}
          </div>
        </div>
        {(onEdit || onRemove) && (
          <div className="flex shrink-0 gap-1">
            {onEdit && (
              <Button variant="ghost" size="icon-sm" aria-label={t("edit", { title: item.title })} onClick={onEdit}>
                <Pencil />
              </Button>
            )}
            {onRemove && (
              <ConfirmButton destructive title={t("confirmRemove", { title: item.title })} onConfirm={onRemove}
                trigger={<Button variant="ghost" size="icon-sm" aria-label={t("remove", { title: item.title })}><Trash2 /></Button>} />
            )}
          </div>
        )}
      </CardHeader>
      <CardContent><p className="text-sm whitespace-pre-line break-words">{item.body}</p></CardContent>
    </Card>
  );
}

/** A list of announcements with "load more"; managers get edit and remove in the "managed" view. */
export function AnnouncementList({ view }: { view: "me" | "managed" }) {
  const t = useTranslations();
  const client = useQueryClient();
  const list = useAnnouncements(view);
  const [editing, setEditing] = useState<Announcement>();
  const remove = useMutation({
    mutationFn: (a: Announcement) => api<void>(`/api/v1/announcements/${a.id}`, { method: "DELETE" }),
    onSuccess: () => client.invalidateQueries({ queryKey: ["announcements"] }),
    onError: (e) => toastError(e, t),
  });
  const items = list.data?.pages.flat() ?? [];
  const manage = view === "managed";
  // review M3: reading "for me" clears the bell's announcement count (once per visit; a failure only keeps the badge)
  const seen = useRef(false);
  useEffect(() => {
    if (view !== "me" || !list.isSuccess || seen.current) return;
    seen.current = true;
    api<void>("/api/v1/me/notifications/read", { method: "POST", body: { announcements: true } })
      .then(() => client.invalidateQueries({ queryKey: NOTIFICATIONS_KEY }))
      .catch(() => undefined);
  }, [view, list.isSuccess, client]);
  return (
    <div className="space-y-3">
      {list.isPending && <Skeleton className="h-32 w-full" />}
      {list.isError && <p className="text-destructive text-sm">{errorText(list.error, t)}</p>}
      {list.isSuccess && items.length === 0 && (
        <p className="text-muted-foreground py-8 text-center text-sm">{t("communication.announcements.none")}</p>
      )}
      {items.map((a) => (
        <AnnouncementCard key={a.id} item={a}
          onEdit={manage ? () => setEditing(a) : undefined}
          onRemove={manage ? () => remove.mutate(a) : undefined} />
      ))}
      <LoadMore hasMore={!!list.hasNextPage} loading={list.isFetchingNextPage} onClick={() => list.fetchNextPage()} />
      {editing && <AnnouncementDialog key={editing.id} editing={editing} open onClose={() => setEditing(undefined)} />}
    </div>
  );
}
