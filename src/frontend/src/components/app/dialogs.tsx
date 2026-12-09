// req: FR-AUTH-006 (one-time temporary password), NFR-USE-02 (confirm risky actions)
"use client";

import { Check, Copy } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState, type ReactNode } from "react";
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
  AlertDialogTrigger,
} from "@/components/ui/alert-dialog";
import { Button } from "@/components/ui/button";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";

/** Asks before a risky action; {@code onConfirm} runs only after "Yes". */
export function ConfirmButton({ trigger, title, onConfirm, destructive }: {
  trigger: ReactNode;
  title: string;
  onConfirm: () => void;
  destructive?: boolean;
}) {
  const t = useTranslations("common");
  return (
    <AlertDialog>
      <AlertDialogTrigger asChild>{trigger}</AlertDialogTrigger>
      <AlertDialogContent>
        <AlertDialogHeader>
          <AlertDialogTitle>{title}</AlertDialogTitle>
          <AlertDialogDescription className="sr-only">{title}</AlertDialogDescription>
        </AlertDialogHeader>
        <AlertDialogFooter>
          <AlertDialogCancel>{t("no")}</AlertDialogCancel>
          <AlertDialogAction variant={destructive ? "destructive" : "default"} onClick={onConfirm}>
            {t("yes")}
          </AlertDialogAction>
        </AlertDialogFooter>
      </AlertDialogContent>
    </AlertDialog>
  );
}

/** Asks before a risky action that the app (not a button) brings up; open while {@code title} is not null. */
export function ConfirmDialog({ title, description, onConfirm, onClose }: {
  title: string | null;
  description?: string;
  onConfirm: () => void;
  onClose: () => void;
}) {
  const t = useTranslations("common");
  return (
    <AlertDialog open={title !== null} onOpenChange={(open) => { if (!open) onClose(); }}>
      <AlertDialogContent>
        <AlertDialogHeader>
          <AlertDialogTitle>{title}</AlertDialogTitle>
          <AlertDialogDescription className={description ? undefined : "sr-only"}>
            {description ?? title}
          </AlertDialogDescription>
        </AlertDialogHeader>
        <AlertDialogFooter>
          <AlertDialogCancel>{t("no")}</AlertDialogCancel>
          <AlertDialogAction onClick={onConfirm}>{t("yes")}</AlertDialogAction>
        </AlertDialogFooter>
      </AlertDialogContent>
    </AlertDialog>
  );
}

/**
 * Shows a temporary password once. It lives only in memory and is gone when the dialog closes.
 */
export function TempPasswordDialog({ name, password, onClose }: {
  name: string;
  password: string | null;
  onClose: () => void;
}) {
  const t = useTranslations();
  const [copied, setCopied] = useState(false);
  const copy = async () => {
    if (!password) return;
    try {
      await navigator.clipboard.writeText(password);
      setCopied(true);
    } catch {
      // clipboard blocked: the password is still visible to copy by hand
    }
  };
  return (
    <Dialog open={password !== null} onOpenChange={(open) => { if (!open) { setCopied(false); onClose(); } }}>
      <DialogContent>
        <DialogHeader>
          <DialogTitle>{t("users.tempPasswordTitle")}</DialogTitle>
          <DialogDescription>{t("users.tempPasswordBody", { name })}</DialogDescription>
        </DialogHeader>
        <div className="bg-muted flex items-center justify-between gap-2 rounded-lg p-3">
          <code className="font-mono text-lg tracking-wider select-all" data-testid="temp-password">{password}</code>
          <Button variant="outline" size="sm" onClick={copy}>
            {copied ? <Check /> : <Copy />}
            {copied ? t("common.copied") : t("common.copy")}
          </Button>
        </div>
        <DialogFooter>
          <Button onClick={() => { setCopied(false); onClose(); }}>{t("common.close")}</Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}

/** "Load more" button under a keyset-paged list. */
export function LoadMore({ hasMore, loading, onClick }: { hasMore: boolean; loading: boolean; onClick: () => void }) {
  const t = useTranslations("common");
  if (!hasMore) return null;
  return (
    <div className="flex justify-center pt-2">
      <Button variant="outline" onClick={onClick} disabled={loading}>
        {loading ? t("loading") : t("loadMore")}
      </Button>
    </div>
  );
}
