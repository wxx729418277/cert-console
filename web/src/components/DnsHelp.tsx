import { useState, useRef, useEffect } from "react";
import * as Popover from "@radix-ui/react-popover";
import { CircleHelp } from "lucide-react";
import { labels } from "../model";

export const dnsHelp: Record<string, string> = {
  dnsSync:
    "用该账号的 AK/SK 读取阿里云托管域名，逐个检查 TXT 查询权限。成功后更新本地托管区域清单和同步时间，供签发时匹配账号。不会修改阿里云解析记录。",
  dnsWrite:
    "选择区域并确认后，会在该区域真实新增一条 TXT 记录。主机名以 _cert-console- 开头，后缀和记录值均为随机字符串。系统回读核对后立即删除这条记录，验证新增、查询和删除权限。若清理失败，请按执行记录手动核查。",
};

export function DnsHelp({ action }: { action: string }) {
  const [mode, setMode] = useState<"closed" | "preview" | "pinned">("closed");
  const timer = useRef<number | undefined>(undefined);
  function cancelClose() {
    window.clearTimeout(timer.current);
  }
  useEffect(() => cancelClose, []);
  function preview() {
    cancelClose();
    setMode((m) => (m === "closed" ? "preview" : m));
  }
  function leave() {
    cancelClose();
    timer.current = window.setTimeout(
      () => setMode((m) => (m === "preview" ? "closed" : m)),
      150,
    );
  }
  const title = labels[action] + "说明";
  return (
    <Popover.Root
      open={mode !== "closed"}
      onOpenChange={(open) => setMode(open ? "pinned" : "closed")}
    >
      <Popover.Trigger
        type="button"
        aria-label={title}
        className="inline-flex size-7 items-center justify-center rounded-full text-slate-500 hover:bg-teal-50"
        onPointerEnter={(e) => {
          if (e.pointerType === "mouse") preview();
        }}
        onPointerLeave={leave}
        onFocus={(e) => {
          if (e.currentTarget.matches(":focus-visible")) preview();
        }}
        onBlur={leave}
        onClick={(e) => {
          e.preventDefault();
          cancelClose();
          setMode((m) => (m === "pinned" ? "closed" : "pinned"));
        }}
      >
        <CircleHelp size={16} aria-hidden="true" />
      </Popover.Trigger>
      <Popover.Portal>
        <Popover.Content
          aria-label={title}
          side="top"
          align="end"
          sideOffset={4}
          collisionPadding={12}
          onOpenAutoFocus={(e) => e.preventDefault()}
          onCloseAutoFocus={(e) => e.preventDefault()}
          onPointerEnter={cancelClose}
          onPointerLeave={leave}
          className="z-50 w-80 max-w-[calc(100vw-24px)] rounded-xl border border-slate-200 bg-white p-4 text-sm shadow-lg"
        >
          <strong
            className={
              action === "dnsWrite" ? "text-amber-800" : "text-teal-800"
            }
          >
            {action === "dnsWrite" ? "会临时写入 DNS" : "只读查询"}
          </strong>
          <p className="mt-1 text-slate-700 break-words">{dnsHelp[action]}</p>
          <Popover.Arrow className="fill-white" />
        </Popover.Content>
      </Popover.Portal>
    </Popover.Root>
  );
}
