import { TaskCard } from "../components/TaskCard";
import { DnsHelp, dnsHelp } from "../components/DnsHelp";
import { useState } from "react";
import {
  Plus,
  Search,
  Globe2,
  CheckCircle2,
  Clock3,
  ShieldAlert,
  RefreshCw,
  Pencil,
  Trash2,
  FolderOpen,
  ChevronRight,
} from "lucide-react";
import * as Alert from "@radix-ui/react-alert-dialog";
import { Editor } from "../components/Editor";
import {
  cn,
  fmt,
  pages,
  labels,
  remaining,
  status,
  type Row,
  type Page,
} from "../model";
const titles: Row = {
  monitors: [
    "证书域名",
    "到期时间 · 北京",
    "剩余时间",
    "提前提醒",
    "状态",
    "监控",
  ],
  accounts: [
    "账号名称",
    "登录账号",
    "证书数量",
    "会员 / 平台日限额",
    "今日用量 / 本地上限",
    "剩余预算",
    "最近同步",
  ],
  clouds: ["账号名称", "连接状态", "托管区域", "最近同步 · 北京", "写入测试"],
  servers: ["名称", "SSH 地址", "登录方式"],

  history: ["时间 · 北京", "操作", "资源", "结果", "详情"],
};
const actions: Row = {
  monitors: ["probe"],
  clouds: ["dnsSync", "dnsWrite"],

  servers: ["test"],
  accounts: ["list", "membership"],
};
const cards = ["全部证书", "正常", "即将到期", "已过期"];
const tips: Row = {
  monitors: "开启监控后按到期时间提醒。关闭后保留证书，不影响签发或部署。",
  certs:
    "每张证书对应一个任务。已有订单可直接绑定，验证、重新申请和部署都在原任务中完成。",
  accounts:
    "会员信息缓存 24 小时。平台日限额按会员等级计算，本机用量按北京时间统计，不包含其他客户端。",
  clouds:
    "保存时自动同步托管域名。签发时按最长域名后缀匹配账号，写入测试需单独确认。",
  servers: "连接前核对主机指纹。通过 SSH 和 SCP 部署，无需安装接收脚本。",
  history: "保留最近 150 条执行结果，点击详情查看日志。",
};
export function Dashboard({
  page,
  db,
  refresh,
  request,
  go,
}: {
  page: Page;
  db: Row;
  refresh: () => Promise<void>;
  request: (p: string, m?: string, b?: Row) => Promise<any>;
  go: (p: Page) => void;
}) {
  const [edit, open] = useState<string | null>(null),
    [zone, setZone] = useState(""),
    [source, setSource] = useState(""),
    [query, search] = useState(""),
    [filter, select] = useState(0),
    [err, fail] = useState(""),
    [pending, ask] = useState<string[]>([]),
    [busy, wait] = useState(false);
  const monitor = page === "monitors",
    log = page === "history",
    now = Date.now();
  const [action, id] = pending,
    entry = db[page][id];
  const destination =
    entry?.servers?.join(", ") +
    " 的 " +
    entry?.deployPath +
    (entry?.reloadNginx
      ? "，检查配置并重载 Nginx，执行 " + entry.reloadCommand + "。"
      : "，不重载 Nginx。");
  const tasks = page === "certs";
  const variants = [
    ["run", "issueDeploy"],
    ["resume", "resumeDeploy"],
    ["renew", "renewDeploy"],
  ].find((pair) => pair.includes(action));
  const all = Object.entries<Row>(db[page]);
  if (monitor) {
    for (const pair of all)
      pair[1] = { ...pair[1], enabled: !db.paused?.[pair[0]] };
    for (const [account, catalog] of Object.entries<Row>(db.catalog || {})) {
      for (const [oid, order] of Object.entries<Row>(catalog.orders || {})) {
        all.push([
          account + "/" + oid,
          { ...order, account, oid, domain: order.domains.join(", ") },
        ]);
      }
    }
  }
  const rows = all.filter(
    ([k, r]) =>
      (!source || source === (r.account ? "cloud-" + r.account : "local")) &&
      (
        k +
        " " +
        (tasks ? db.progress[k]?.id || "" : "") +
        " " +
        JSON.stringify(r)
      )
        .toLowerCase()
        .includes(query.toLowerCase()) &&
      (!filter || status(r, now) === cards[filter]),
  );
  if (monitor)
    rows.sort(
      (a, b) =>
        (Date.parse(a[1].online && a[1].actual ? a[1].actual : a[1].expiry) ||
          Infinity) -
        (Date.parse(b[1].online && b[1].actual ? b[1].actual : b[1].expiry) ||
          Infinity),
    );
  const add = (
    <button className="primary" onClick={() => open("")}>
      <Plus size={17} />
      {pages[page][2]}
    </button>
  );
  const version = "?version=" + db.version;
  async function watch(k: string, r: Row, enabled: boolean, days: number) {
    wait(true);
    fail("");
    try {
      const path = r.account
        ? "cloud-" + r.account + "/" + r.oid
        : "local/" + k;
      await request(
        "/api/watch/" +
          path +
          version +
          "&enabled=" +
          enabled +
          "&days=" +
          days,
        "PUT",
      );
      await refresh();
    } catch (e) {
      fail((e as Error).message);
    } finally {
      wait(false);
    }
  }
  async function execute() {
    wait(true);
    fail("");
    try {
      await request(
        action === "dnsWrite"
          ? "/api/dns/" +
              id +
              "/verify" +
              version +
              "&confirmed=true&zone=" +
              encodeURIComponent(zone)
          : (action === "remove" ? "/api/" + page : "/api/tasks/" + action) +
              "/" +
              id +
              version,
        action === "remove" ? "DELETE" : "POST",
      );
      ask([]);
      await refresh();
      if (tasks || action === "membership") return;
      if (action === "list") go("monitors");
      else if (action !== "remove" && page !== "clouds") go("history");
    } catch (e) {
      fail((e as Error).message);
    } finally {
      wait(false);
    }
  }
  function cells(k: string, r: Row) {
    switch (page) {
      case "monitors": {
        const days = remaining(r, now),
          s = status(r, now);
        return [
          <div>
            <div className="max-w-72 whitespace-normal break-all font-semibold">
              {r.domain || "无域名"}
            </div>
            <small>
              {r.account
                ? r.account +
                  " · " +
                  r.oid +
                  " · " +
                  (r.state || r.ca || "来此加密")
                : r.online
                  ? "自动检测"
                  : "手动配置"}
              {r.failed && <span className="text-red-700"> · 检测失败</span>}
            </small>
          </div>,
          <div>
            {fmt(r.online && r.actual ? r.actual : r.expiry)}
            <small>
              {r.account
                ? r.ca
                : r.online && r.actual
                  ? "线上证书"
                  : "手填时间"}
              {r.actual && !r.online && " · 实测 " + fmt(r.actual)}
            </small>
          </div>,
          !Number.isFinite(days) ? "—" : days <= 0 ? "已到期" : days + " 天",
          r.account ? (
            <form
              onSubmit={(e) => {
                e.preventDefault();
                const v = Number(new FormData(e.currentTarget).get("days"));
                if (v !== r.days) watch(k, r, r.enabled, v);
              }}
              className="flex gap-1 items-center"
            >
              <input
                key={r.days}
                type="number"
                name="days"
                aria-label={r.domain + " 提前提醒天数"}
                min={0}
                max={999}
                required
                defaultValue={r.days}
                className="w-19"
                disabled={busy || !!db.running}
              />
              <span>天</span>
              <button
                disabled={busy || !!db.running}
                className="text-teal-700 text-xs"
              >
                保存
              </button>
            </form>
          ) : (
            r.days + " 天"
          ),
          <span
            className={cn(
              "badge",
              s === "已过期"
                ? "bad"
                : s === "正常"
                  ? "good"
                  : s === "即将到期"
                    ? "warn"
                    : "bg-slate-100 text-slate-600",
            )}
          >
            {s}
          </span>,
          <button
            role="switch"
            aria-label={r.domain + " 监控 " + (r.account || "")}
            aria-checked={r.enabled}
            disabled={busy || !!db.running}
            onClick={() => watch(k, r, !r.enabled, Number(r.days))}
            className={cn(
              "flex w-10 rounded-full p-1",
              r.enabled
                ? "bg-teal-700 justify-end"
                : "bg-slate-300 justify-start",
            )}
          >
            <span className="size-4 bg-white rounded-full" />
          </button>,
        ];
      }
      case "accounts": {
        const q = db.limits[k],
          left = (limit: number) =>
            limit ? Math.max(0, limit - q.used) + " 次" : "不限";
        return [
          k,
          r.user,
          db.catalog?.[k]?.orders
            ? Object.keys(db.catalog[k].orders).length
            : "—",
          <div>
            <b>{q.tier}</b> ·{" "}
            {q.checked ? (q.cap ? q.cap + " 次" : "暂不限") : "待查询"}
            {q.end && <small>到期 {q.end}</small>}
            <small>
              {q.stale
                ? "待刷新，采用普通预算"
                : "更新于 " + fmt(new Date(q.checked * 1000).toISOString())}
            </small>
          </div>,
          q.used + " / " + (q.budget || "不限"),
          <div>
            {left(q.budget)}
            <small>可查询 {left(q.query)}</small>
          </div>,
          db.catalog?.[k]?.error || fmt(db.catalog?.[k]?.synced),
        ];
      }
      case "clouds":
        return [
          k,
          <div className="max-w-52 whitespace-normal">
            <span
              className={cn(
                "badge",
                r.error ? "bad" : r.synced ? "good" : "warn",
              )}
            >
              {db.running === "dnsSync / " + k
                ? "正在同步"
                : r.error
                  ? r.error.includes("权限不足")
                    ? "权限不足"
                    : r.error.includes("凭据失效")
                      ? "凭据失效"
                      : "同步失败"
                  : r.synced
                    ? "连接正常"
                    : "尚未校验"}
            </span>
            {r.error && (
              <small className="break-all text-red-700">
                {r.error} · 已保留原区域
              </small>
            )}
          </div>,
          <details>
            <summary>{r.zones.length} 个区域</summary>
            <div className="max-h-48 overflow-auto max-w-60">
              {r.zones.map((z: string) => (
                <div key={z}>{z}</div>
              ))}
            </div>
          </details>,
          fmt(r.synced),
          r.writeTime ? (
            <div className="max-w-56 whitespace-normal break-all">
              <span className={r.writeOk ? "text-teal-800" : "text-red-700"}>
                {r.writeOk ? "通过" : "未通过"} · {r.writeZone}
              </span>
              <small>{fmt(r.writeTime)}</small>
              {!r.writeOk && (
                <small className="text-red-700">{r.writeMessage}</small>
              )}
            </div>
          ) : (
            "未测试"
          ),
        ];
      case "servers":
        return [
          k,
          r.user + "@" + r.host + ":" + r.port,
          r.mode === "key" ? "私钥" : "密码",
        ];
      case "history":
        return [
          fmt(r.time),
          labels[r.action],
          r.name,
          <span className={cn("badge", r.ok ? "good" : "bad")}>
            {r.ok ? "成功" : "失败"}
          </span>,
          <details>
            <summary>查看详情</summary>
            <pre className="whitespace-pre-wrap break-all max-w-md py-2">
              {r.message || "无返回记录"}
            </pre>
          </details>,
        ];
    }
  }
  return (
    <>
      <header className="flex gap-3 justify-between items-start mb-7">
        <div>
          <h1 className="text-2xl font-semibold text-slate-950">
            {pages[page][1]}
          </h1>
          <p className="text-slate-500 mt-2">{tips[page]}</p>
        </div>
        {!log && all.length > 0 && add}
      </header>
      {db.running && (
        <button
          className="mb-5 bg-teal-50 rounded-lg p-3 text-teal-800 flex items-center gap-2"
          onClick={() => go("history")}
        >
          任务运行中 · {db.running}
          <ChevronRight size={15} />
        </button>
      )}
      {monitor &&
        Object.entries<Row>(db.catalog || {}).map(([a, c]) =>
          c.error ? (
            <p key={a} role="alert" className="mb-3">
              {a} 同步失败 · {c.error}{" "}
              {c.synced && " · 当前显示 " + fmt(c.synced) + " 的清单"}
            </p>
          ) : null,
        )}
      {monitor && (
        <div className="grid grid-cols-2 xl:grid-cols-4 gap-3 mb-6">
          {cards.map((s, i) => {
            const Icon = [Globe2, CheckCircle2, Clock3, ShieldAlert][i];
            return (
              <button
                key={s}
                aria-pressed={filter === i}
                onClick={() => select(i)}
                className={cn(
                  "box text-left p-5 flex justify-between items-center",
                  filter === i ? "border-teal-600" : "hover:border-slate-400",
                )}
              >
                <div>
                  <span className="text-slate-500">{s}</span>
                  <div className="text-3xl mt-2 font-semibold">
                    {i
                      ? all.filter(([, row]) => status(row, now) === s).length
                      : all.length}
                  </div>
                </div>
                <div
                  className={cn(
                    "rounded-xl p-2.5",
                    ["bg-slate-100", "good", "warn", "bad"][i],
                  )}
                >
                  <Icon size={21} />
                </div>
              </button>
            );
          })}
        </div>
      )}
      {!pending.length && err && <p role="alert">{err}</p>}
      <section className="box overflow-hidden">
        <div className="flex items-center gap-2 p-5 flex-wrap">
          <h2
            className={cn(
              "mr-auto font-semibold text-base",
              tasks && "max-sm:w-full",
            )}
          >
            {monitor ? "证书清单" : tasks ? "证书任务" : pages[page][1]}{" "}
            <span className="ml-1 text-sm text-slate-500">{rows.length}</span>
          </h2>
          {monitor && Object.keys(db.accounts).length > 0 && (
            <>
              <select
                aria-label="证书来源"
                className="max-w-44"
                value={source}
                onChange={(e) => setSource(e.target.value)}
              >
                <option value="">全部来源</option>
                <option value="local">手动添加</option>
                {Object.keys(db.accounts).map((a) => (
                  <option key={a} value={"cloud-" + a}>
                    {a}
                  </option>
                ))}
              </select>
              {(source.startsWith("cloud-") ||
                (!source && Object.keys(db.accounts).length === 1)) && (
                <button
                  disabled={!!db.running}
                  className="btn"
                  onClick={() =>
                    ask([
                      "list",
                      source.slice(6) || Object.keys(db.accounts)[0],
                    ])
                  }
                >
                  同步证书
                </button>
              )}
            </>
          )}
          <label className={cn("relative", tasks && "max-sm:flex-1")}>
            <Search
              className="absolute left-3 top-3 text-slate-400"
              size={16}
            />
            <input
              className={cn("pl-9", tasks ? "w-full sm:w-48" : "w-48")}
              aria-label="搜索"
              placeholder={monitor || tasks ? "搜索域名或名称" : "搜索记录"}
              value={query}
              onChange={(e) => search(e.target.value)}
            />
          </label>
          <button
            className="btn"
            aria-label="刷新"
            onClick={() => refresh().catch((e) => fail(e.message))}
          >
            <RefreshCw size={16} />
          </button>
        </div>
        {tasks ? (
          rows.map(([name, job]) => (
            <TaskCard
              name={name}
              key={name}
              db={db}
              busy={busy || !!db.running}
              edit={() => open(name)}
              ask={(a) => {
                fail("");
                ask([a, name]);
              }}
              toggle={async () => {
                wait(true);
                fail("");
                try {
                  await request("/api/certs/" + name + version, "PUT", {
                    ...job,
                    autoPoll: !job.autoPoll,
                  });
                  await refresh();
                } catch (e) {
                  fail((e as Error).message);
                } finally {
                  wait(false);
                }
              }}
            />
          ))
        ) : (
          <div className="overflow-x-auto">
            <table>
              <thead>
                <tr>
                  {titles[page].map((s: string) => (
                    <th key={s}>{s}</th>
                  ))}
                  {!log && <th>操作</th>}
                </tr>
              </thead>
              <tbody>
                {rows.map(([k, r]) => (
                  <tr key={k}>
                    {cells(k, r)?.map((c, i) => (
                      <td key={i}>{c}</td>
                    ))}
                    {!log && (
                      <td>
                        <div className="flex gap-3 items-center">
                          {monitor && r.account ? (
                            <button
                              className="text-teal-700"
                              disabled={!!db.running}
                              onClick={() => ask(["list", r.account])}
                            >
                              同步账号
                            </button>
                          ) : (
                            <>
                              {(actions[page] || []).map((a: string) => (
                                <span
                                  key={a}
                                  className="inline-flex items-center"
                                >
                                  {" "}
                                  <button
                                    disabled={
                                      !!db.running ||
                                      (a === "dnsWrite" &&
                                        (!r.synced ||
                                          !!r.error ||
                                          !r.zones.length))
                                    }
                                    className="text-teal-700"
                                    onClick={() => {
                                      fail("");
                                      setZone("");
                                      ask([a, k]);
                                    }}
                                  >
                                    {labels[a]}
                                  </button>
                                  {page === "clouds" && <DnsHelp action={a} />}
                                </span>
                              ))}
                              <button
                                aria-label={"编辑 " + k}
                                onClick={() => open(k)}
                              >
                                <Pencil size={15} />
                              </button>
                              <button
                                aria-label={"删除 " + k}
                                onClick={() => {
                                  fail("");
                                  ask(["remove", k]);
                                }}
                              >
                                <Trash2 size={15} />
                              </button>
                            </>
                          )}
                        </div>
                      </td>
                    )}
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
        {!rows.length && (
          <div className="grid justify-items-center py-16 gap-4 text-slate-500">
            <FolderOpen size={32} strokeWidth={1.5} />
            {all.length
              ? "没有符合条件的记录"
              : log
                ? "暂无执行记录"
                : monitor
                  ? "添加第一个域名，设置证书到期提醒"
                  : "暂无配置"}
            {!all.length && !log && add}
          </div>
        )}
      </section>
      {edit !== null && (
        <Editor
          id={edit}
          page={page}
          db={db}
          close={() => open(null)}
          loadOptions={async (account) => {
            await request(
              "/api/tasks/options/" + encodeURIComponent(account) + version,
              "POST",
            );
            await refresh();
          }}
          save={async (name, data, start) => {
            await request(
              "/api/" + page + "/" + encodeURIComponent(name) + version,
              "PUT",
              data,
            );
            await refresh();
            open(null);
            search("");
            select(0);
            setSource("");
            if (start) ask([start, name]);
            if (page === "accounts" && data.token) go("monitors");
          }}
        />
      )}
      <Alert.Root
        open={!!action}
        onOpenChange={(o) => {
          if (!o && !busy) {
            ask([]);
            fail("");
          }
        }}
      >
        <Alert.Portal>
          <Alert.Overlay className="overlay" />
          <Alert.Content className="panel">
            <Alert.Title className="text-lg font-semibold">
              {labels[action] || "删除配置"} · {entry?.domain || id}
            </Alert.Title>
            <Alert.Description className="my-5 text-slate-600 break-all">
              {
                (
                  {
                    ...dnsHelp,
                    remove: "只删除本地配置，不撤销证书或更改服务器。",
                    probe: "连接该域名的公网 443 端口，读取证书到期时间。",
                    inspect:
                      "查询一次平台订单状态，消耗 API 额度。今日还可查询 " +
                      (db.limits?.[entry?.account]?.query
                        ? Math.max(
                            0,
                            db.limits[entry.account].query -
                              db.limits[entry.account].used,
                          ) + " 次"
                        : "不限次数") +
                      "。订单完成或失效后会清理本任务的验证记录，不会申请、提交验证或部署。",
                    ...(variants
                      ? {
                          [action]:
                            (variants[0] === "renew"
                              ? "重新申请将生成新证书。系统会先查询平台许可，允许时才发起重申。"
                              : variants[0] === "resume"
                                ? "继续当前订单，不会创建新订单。"
                                : "向来此加密提交新申请。") +
                            "系统将按需写入 TXT 并提交域名验证。" +
                            (entry?.autoPoll
                              ? "将按计划自动跟进，超时后可手动继续。"
                              : "自动查询已关闭，等待期间需要手动继续。"),
                        }
                      : {}),
                    deploy: "将下载证书和私钥，部署到 " + destination,
                    membership:
                      "立即查询该账号的会员等级和到期时间，更新 24 小时缓存。会占用 API 额度。",
                    list: "同步该账号下的全部证书，将消耗 API 额度。已有监控设置会保留。",
                    test: "使用保存的凭据测试 SSH 连接，不执行远端命令。",
                  } as Row
                )[action]
              }
            </Alert.Description>
            {tasks && entry && action !== "remove" && (
              <div className="grid gap-3 text-sm">
                <div className="bg-slate-50 p-3 rounded-lg break-all">
                  <b>{entry.domains.join(", ")}</b>
                  <small>
                    账号 {entry.account} ·{" "}
                    {db.progress[id]?.id || entry.order_id || "新订单"}
                  </small>
                </div>
                {variants && (
                  <>
                    <label className="flex gap-2 items-center">
                      <input
                        type="checkbox"
                        checked={action === variants[1]}
                        onChange={(e) =>
                          ask([variants[e.target.checked ? 1 : 0], id])
                        }
                      />
                      本次签发后部署到服务器
                    </label>
                    <p className="text-slate-600 break-all">
                      {action === variants[1]
                        ? "部署到 " + destination
                        : "本次只签发，不部署。原订单若有待执行的部署安排，将取消该安排。每日策略仍按配置执行。"}
                    </p>
                  </>
                )}
                {action === "inspect" &&
                  entry.autoPoll &&
                  db.progress[id]?.nextPoll > 0 && (
                    <p>已安排的自动部署会在下一轮自动查询时继续。</p>
                  )}
              </div>
            )}
            {action === "dnsWrite" && (
              <label className="grid gap-2 mb-4">
                测试区域
                <select value={zone} onChange={(e) => setZone(e.target.value)}>
                  <option value="">请选择一个托管区域</option>
                  {entry?.zones.map((z: string) => (
                    <option key={z}>{z}</option>
                  ))}
                </select>
              </label>
            )}
            {err && <p role="alert">{err}</p>}
            <div className="flex gap-3 justify-end mt-5">
              <Alert.Cancel disabled={busy} className="btn">
                取消
              </Alert.Cancel>
              <button
                className={cn("primary", action === "remove" && "bg-red-700")}
                disabled={busy || (action === "dnsWrite" && !zone)}
                onClick={execute}
              >
                确认{labels[action] || "删除"}
              </button>
            </div>
          </Alert.Content>
        </Alert.Portal>
      </Alert.Root>
    </>
  );
}
