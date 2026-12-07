// req: S1-T15, FR-ORG-002 (gazetteer import), API-LOC-04 (SYSTEM_ADMIN, text/csv)
"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { LoaderCircle, Upload } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { PageHeader } from "@/components/app/page-header";
import { Alert, AlertDescription } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardFooter, CardHeader, CardTitle } from "@/components/ui/card";
import { Field, FieldDescription, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { Skeleton } from "@/components/ui/skeleton";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { useAppLocale } from "@/hooks/use-me";
import { useProvinces } from "@/hooks/use-reference";
import { api } from "@/lib/api";
import { errorText, toastError } from "@/lib/errors";
import { formatNumber } from "@/lib/khmer";

/** Larger files are refused before upload (the national gazetteer is well under this). */
const MAX_BYTES = 5 * 1024 * 1024;

type Result = { districts: number; communes: number };

export default function LocationsPage() {
  const t = useTranslations();
  const locale = useAppLocale();
  const client = useQueryClient();
  const provinces = useProvinces();
  const [file, setFile] = useState<File | null>(null);
  const [result, setResult] = useState<Result | null>(null);

  const upload = useMutation({
    mutationFn: async (f: File) => {
      if (f.size > MAX_BYTES) throw new Error("too large");
      return api<Result>("/api/v1/locations/import", { method: "POST", text: await f.text(), contentType: "text/csv" });
    },
    onSuccess: (r) => {
      setResult(r);
      client.invalidateQueries({ queryKey: ["districts"] });
      client.invalidateQueries({ queryKey: ["communes"] });
      toast.success(t("common.saved"));
    },
    onError: (e) => (e.message === "too large" ? toast.error(t("locations.tooLarge")) : toastError(e, t)),
  });

  return (
    <>
      <PageHeader title={t("locations.title")} description={t("locations.subtitle")} />
      <Card>
        <CardHeader>
          <CardTitle>{t("locations.import")}</CardTitle>
          <CardDescription>{t("locations.format")}</CardDescription>
        </CardHeader>
        <CardContent className="space-y-4">
          <Field>
            <FieldLabel htmlFor="csv">{t("locations.file")}</FieldLabel>
            <Input id="csv" type="file" accept=".csv,text/csv"
              onChange={(e) => { setFile(e.target.files?.[0] ?? null); setResult(null); }} />
            <FieldDescription>CSV · UTF-8</FieldDescription>
          </Field>
          {result && (
            <Alert>
              <AlertDescription>
                {t("locations.result", {
                  districts: formatNumber(result.districts, locale),
                  communes: formatNumber(result.communes, locale),
                })}
              </AlertDescription>
            </Alert>
          )}
        </CardContent>
        <CardFooter className="justify-end">
          <Button disabled={!file || upload.isPending} onClick={() => file && upload.mutate(file)}>
            {upload.isPending ? <LoaderCircle className="animate-spin" /> : <Upload />}
            {t("locations.import")}
          </Button>
        </CardFooter>
      </Card>

      <Card className="py-0">
        <CardHeader className="pt-6"><CardTitle>{t("locations.provinces")}</CardTitle></CardHeader>
        <Table>
          <TableHeader>
            <TableRow>
              <TableHead className="w-24">{t("locations.code")}</TableHead>
              <TableHead>{t("schools.nameKh")}</TableHead>
              <TableHead className="hidden sm:table-cell">{t("schools.nameEn")}</TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            {provinces.isPending && (
              <TableRow><TableCell colSpan={3}><Skeleton className="h-5 w-full" /></TableCell></TableRow>
            )}
            {provinces.isError && (
              <TableRow><TableCell colSpan={3} className="text-destructive py-8 text-center">
                {errorText(provinces.error, t)}
              </TableCell></TableRow>
            )}
            {provinces.data?.map((p) => (
              <TableRow key={p.id}>
                <TableCell className="font-mono">{formatNumber(p.code, locale)}</TableCell>
                <TableCell>{p.nameKh}</TableCell>
                <TableCell className="hidden sm:table-cell">{p.nameEn}</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </Card>
    </>
  );
}
