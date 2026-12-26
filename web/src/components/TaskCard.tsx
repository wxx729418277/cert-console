import {
  Check,
  Clock3,
  ChevronRight,
  Settings2,
  Trash2,
  Server,
  RefreshCw,
} from "lucide-react";
import { cn, fmt, labels, type Row } from "../model";

const stages = ["申请 / 绑定", "DNS 验证", "证书签发", "服务器部署"];
const time = (v: number) => fmt(new Date(v * 1000).toISOString());
export function TaskCard({
  name,
  db,
  ask,
  edit,
  toggle,
  busy,
}: {
  name: string;
  db: Row;
  ask: (action: string) => void;
  edit: () => void;
  toggle: () => void;
  busy: boolean;
}) {
  const job = db.certs[name],
    p = db.progress[name] || {},
    order = p.id || job.order_id;
  const signed = p.status === 6,
    expired = p.status === 8,
    known = p.status != null;
  const done: string[] = p.completed || [];
  const finished =
    signed && job.servers.length > 0 && done.length === job.servers.length;
  const planned =
    p.waiting &&
    (p.deployPending || (p.automatic && job.enabled && job.autoDeploy));
  const scheduled = !!(job.autoPoll && p.waiting && p.nextPoll);
  const checking =
    (scheduled && db.running === "poll / " + job.account) ||
    db.running?.endsWith(" / " + name);
  const current = finished
    ? 4
    : signed
      ? 3
      : [4, 5].includes(p.status)
        ? 2
        : [2, 3].includes(p.status)
          ? 1
          : 0;
  const blocked = p.uncertain || p.verifyUnknown;
  const state = p.uncertain
    ? "下单结果待核对"
    : p.verifyUnknown
      ? "验证提交待核对"
      : !order
        ? "待申请"
        : !known
          ? "待查询订单"
          : expired
            ? "已失效"
            : finished
              ? "已部署"
              : signed
                ? done.length
                  ? "部分已部署"
                  : "已签发 · 待部署"
                : p.status === 0
                  ? "订单创建中"
                  : p.status === 2
                    ? p.submitted
                      ? "平台已接受验证请求"
                      : p.txtReady
                        ? "等待 TXT 生效"
                        : "待验证域名"
                    : p.status === 3
                      ? "DNS 验证中"
                      : "签发中";
  const description = blocked
    ? "请先在来此加密核对订单，避免重复提交。"
    : !order
      ? "确认域名后发起新申请，系统将自动匹配阿里云 DNS。"
      : !known
        ? "先查询已有订单，再根据平台状态继续验证、部署或重新申请。"
        : expired
          ? "原证书已失效。重新申请前会检查平台是否允许重申。"
          : finished
            ? "当前证书已部署到全部目标。"
            : signed
              ? scheduled && planned
                ? "下一轮将自动部署，也可以立即部署。"
                : "证书已就绪，可部署到下方目标。"
              : scheduled
                ? planned
                  ? "自动跟进中，签发后将部署。"
                  : "自动跟进中，签发后等待手动部署。"
                : "继续验证将推进当前订单，不会重复申请。";
  const primary = blocked
    ? p.uncertain
      ? ""
      : "inspect"
    : !order
      ? "issueDeploy"
      : !known
        ? "inspect"
        : expired
          ? "renew"
          : finished
            ? ""
            : signed
              ? "deploy"
              : scheduled
                ? "inspect"
                : planned
                  ? "resumeDeploy"
                  : "resume";
  const other =
    !blocked && known && !signed && !expired && scheduled
      ? planned
        ? "resumeDeploy"
        : "resume"
      : "";
  const last = db.history.find((h: Row) =>
    h.action === "poll"
      ? h.name === job.account &&
        h.message
          ?.split("\n")
          .some((line: string) => line.startsWith(name + " "))
      : h.name === name &&
        [
          "auto",
          "inspect",
          "issueDeploy",
          "deploy",
          "run",
          "renew",
          "renewDeploy",
          "resume",
          "resumeDeploy",
        ].includes(h.action),
  );
  const line =
    last?.action === "poll"
      ? last.message
          .split("\n")
          .find((x: string) => x.startsWith(name + " "))
          ?.slice(name.length + 1)
      : last?.message;
  const failure =
    last &&
    !last.ok &&
    (last.action !== "poll" ||
      !last.message.includes("\n") ||
      line?.startsWith("失败 · "));
  return (
    <article
      className="border-t border-slate-200 px-5 py-5 grid gap-4"
      aria-label={name}
    >
      <div className="flex items-start gap-3 flex-wrap">
        <div className="flex-1 min-w-48">
          <div className="flex items-center gap-2 flex-wrap">
            <h3 className="font-semibold text-base text-slate-950 break-all">
              {job.domains.join(" · ")}
            </h3>
            <span
              className={cn(
                "badge",
                blocked || expired ? "bad" : finished ? "good" : "warn",
              )}
            >
              {state}
            </span>
          </div>
          <p className="text-xs text-slate-500 mt-1 break-all">
            {name}　·　账号 {job.account}
            {order && "　·　订单 " + order}
            {signed && p.expires && "　·　到期 " + p.expires}
          </p>
        </div>
        <div className="flex gap-2 items-center flex-wrap">
          {known && !blocked && primary !== "inspect" && (
            <button
              className="btn"
              disabled={busy}
              onClick={() => ask("inspect")}
            >
              <RefreshCw size={14} />
              手动检查
            </button>
          )}
          {other && (
            <button className="btn" disabled={busy} onClick={() => ask(other)}>
              继续验证
            </button>
          )}
          {signed && !blocked && !p.waiting && (
            <button
              className="btn"
              disabled={busy}
              onClick={() => ask("renew")}
            >
              重新申请
            </button>
          )}
          {primary && (
            <button
              className="primary"
              disabled={busy}
              onClick={() => ask(primary)}
            >
              {primary === "inspect" && !known ? "查询订单" : labels[primary]}
              <ChevronRight size={15} />
            </button>
          )}
        </div>
      </div>
      <div className="rounded-xl bg-slate-50 px-4 py-4">
        <ol aria-label="任务进度" className="flex items-center">
          {stages.map((s, i) => (
            <li
              key={s}
              className={cn(
                "flex items-center",
                i < 3 && "flex-1",
                i > current
                  ? "text-slate-500"
                  : i === current
                    ? "text-teal-800 font-semibold"
                    : "text-slate-700",
              )}
              aria-current={i === current ? "step" : undefined}
            >
              <div className="flex flex-col sm:flex-row items-center gap-1 sm:gap-2 text-xs sm:text-sm">
                <span
                  className={cn(
                    "rounded-full size-6 inline-grid place-items-center text-xs",
                    i < current
                      ? "bg-teal-100 text-teal-800"
                      : i === current
                        ? "bg-teal-700 text-white"
                        : "border border-slate-300",
                  )}
                >
                  {i < current ? <Check size={14} aria-label="完成" /> : i + 1}
                </span>
                <span>
                  {i === 0 ? (job.order_id ? "绑定订单" : "证书申请") : s}
                </span>
              </div>
              {i < 3 && (
                <span
                  className={cn(
                    "h-px mx-1 sm:mx-4 flex-1",
                    i < current ? "bg-teal-500" : "bg-slate-200",
                  )}
                />
              )}
            </li>
          ))}
        </ol>
        <div className="mt-4 flex flex-wrap items-center gap-2 text-sm">
          <p className="mr-auto">
            {checking ? "正在处理，请稍候…" : description}
          </p>
          {scheduled ? (
            <span className="text-xs text-teal-800 flex gap-1 items-center">
              <Clock3 size={14} />
              下次检查 {time(p.nextPoll)}
            </span>
          ) : p.checked ? (
            <span className="text-xs text-slate-500">
              上次检查 {time(p.checked)}
            </span>
          ) : null}
        </div>
      </div>
      {failure && (
        <p role="alert" className="break-all">
          上次{labels[last.action]}失败 · {line?.replace(/^失败 · /, "")}
        </p>
      )}
      <div className="flex flex-wrap gap-3 items-center text-xs text-slate-600">
        <div className="flex gap-2 items-start mr-auto min-w-0">
          <Server size={16} className="shrink-0" />
          <div className="break-all">
            {job.servers
              .map((h: string) => (done.includes(h) ? h + " ✓" : h))
              .join("、")}
            　·　{job.reloadNginx ? "部署后重载 Nginx" : "不重载 Nginx"}
            <p className="font-mono text-slate-500 mt-1">{job.deployPath}</p>
          </div>
        </div>
        <span>
          {job.enabled
            ? "提前 " +
              job.renewDays +
              " 天续签" +
              (job.autoDeploy ? "并部署" : "")
            : "手动续签"}
        </span>
        <button
          role="switch"
          aria-label={name + " 自动查询 DNS 认证"}
          aria-checked={job.autoPoll}
          disabled={busy}
          onClick={toggle}
          className="flex items-center gap-2 py-2"
        >
          <span
            className={cn(
              "flex w-8 p-1 rounded-full",
              job.autoPoll ? "bg-teal-700 justify-end" : "bg-slate-300",
            )}
          >
            <span className="size-3 rounded-full bg-white" />
          </span>
          自动查询
        </button>
        <button
          className="flex items-center gap-1 py-2"
          disabled={busy}
          onClick={edit}
          aria-label={"编辑 " + name}
        >
          <Settings2 size={15} />
          编辑
        </button>
        <button
          disabled={busy}
          onClick={() => ask("remove")}
          aria-label={"删除 " + name}
          className="p-2 hover:text-red-700"
        >
          <Trash2 size={15} />
        </button>
      </div>
      {last && (
        <details className="text-xs text-slate-500">
          <summary>
            最近执行 · {fmt(last.time)}　{labels[last.action]}
          </summary>
          <p className="mt-2 break-all">{line}</p>
        </details>
      )}
    </article>
  );
}
