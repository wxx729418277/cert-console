import { useState } from "react";
import * as Dialog from "@radix-ui/react-dialog";
import { X } from "lucide-react";
import {
  cn,
  fields,
  defaults,
  dateInput,
  pages,
  type Page,
  type Row,
} from "../model";
type Props = {
  page: Page;
  id: string;
  db: Row;
  close: () => void;
  loadOptions: (account: string) => Promise<void>;
  save: (name: string, data: Row, start?: string) => Promise<void>;
};
export function Editor({ page, id, db, close, save, loadOptions }: Props) {
  const [form, set] = useState<Row>({
    ...defaults[page],
    ...(id ? db[page][id] : {}),
    name: id,
  });
  const task = page === "certs";
  const [step, stepTo] = useState(0);
  const groups = [
    ["name", "account", "domains", "order_id"],
    ["servers", "deployPath", "reloadNginx", "reloadCommand"],
    ["autoPoll", "enabled", "renewDays", "autoDeploy"],
  ];
  const domains = Array.isArray(form.domains)
    ? form.domains
    : String(form.domains || "")
        .split(/[,，\s]+/)
        .filter(Boolean);
  const zones = Object.entries<Row>(db.clouds || {})
    .flatMap(([cloud, c]) =>
      (c.zones || []).map((zone: string) => ({ cloud, zone })),
    )
    .sort((a, b) => b.zone.length - a.zone.length);
  const matches = domains.map((d: string) =>
    zones.find(({ zone }) => d === zone || d.endsWith("." + zone)),
  );
  const [mode, setMode] = useState(id && form.order_id ? "input" : "new");
  const manual = mode !== "existing";
  const bound = task && !!db.progress?.[id]?.id;
  const [loading, load] = useState(false);
  const catalog = db.catalog?.[form.account];
  const getting = loading || db.running === "list / " + form.account;
  async function fetchOptions(account: string) {
    if (!account) return;
    fail("");
    load(true);
    try {
      await loadOptions(account);
    } catch (e) {
      fail((e as Error).message);
    } finally {
      load(false);
    }
  }
  const [error, fail] = useState("");
  const [busy, wait] = useState(false);
  const change = (key: string, val: any) =>
    set({
      ...form,
      [key]: val,
      ...(page === "certs" &&
      key === "name" &&
      (!form.deployPath ||
        form.deployPath === "/etc/nginx/managed/" + form.name + "/current")
        ? { deployPath: "/etc/nginx/managed/" + val + "/current" }
        : {}),
      ...(key === "enabled" && !val ? { autoDeploy: false } : {}),
    });
  const spec =
    page === "monitors"
      ? fields[page]
      : [
          ["name", "配置名称", "text", "英文、数字、下划线或短横线"],
          ...fields[page],
        ];
  return (
    <Dialog.Root open onOpenChange={(v) => !v && !busy && close()}>
      <Dialog.Portal>
        <Dialog.Overlay className="overlay" />
        <Dialog.Content className={cn("panel", task && "max-w-xl")}>
          <div className="flex items-center justify-between">
            <Dialog.Title className="text-lg font-semibold">
              {id ? "编辑配置" : pages[page][2]}
            </Dialog.Title>
            <Dialog.Close aria-label="关闭">
              <X size={18} />
            </Dialog.Close>
          </div>
          <Dialog.Description className="mt-2 mb-5 text-sm text-slate-500">
            {page === "clouds"
              ? "保存时自动查询托管域名并检查 TXT 查询权限，不会修改解析记录。编辑时凭据留空保留原值。"
              : page === "monitors"
                ? "默认按手填时间提醒。开启检测后优先使用线上到期时间，手填日期将保留。"
                : page === "certs"
                  ? "保存配置后可单独确认本次执行。每日自动任务按设置独立运行。"
                  : id
                    ? "凭据留空将保留原值。"
                    : "敏感凭据加密保存，保存后无法查看。"}
          </Dialog.Description>
          {task && (
            <ol className="flex gap-2 mb-5" aria-label="创建步骤">
              {["证书与域名", "部署目标", "执行设置"].map((title, i) => (
                <li
                  key={title}
                  aria-current={i === step ? "step" : undefined}
                  className={cn(
                    "flex-1 border-b-2 pb-3 text-xs sm:text-sm",
                    step >= i
                      ? "border-teal-700 text-teal-800"
                      : "border-slate-200 text-slate-500",
                  )}
                >
                  <span
                    className={cn(
                      "inline-grid place-items-center mr-1 size-5 rounded-full text-xs",
                      step >= i ? "bg-teal-700 text-white" : "bg-slate-100",
                    )}
                  >
                    {i + 1}
                  </span>
                  {title}
                </li>
              ))}
            </ol>
          )}
          <form
            className="grid gap-4"
            onSubmit={async (e) => {
              e.preventDefault();
              fail("");
              if (task && step < 2) {
                if (!id && !step && Object.hasOwn(db.certs, form.name))
                  return fail("该名称已有任务，请换一个任务名称。");
                if (!step && (!domains.length || !matches.every(Boolean)))
                  return fail(
                    "请填写证书域名，并在阿里云 DNS 中同步对应区域。",
                  );
                if (step === 1 && !form.servers?.length)
                  return fail("请选择至少一台目标服务器。");
                stepTo(step + 1);
                e.currentTarget.closest(".panel")?.scrollTo(0, 0);
                return;
              }
              const start =
                (e.nativeEvent as SubmitEvent).submitter?.getAttribute(
                  "value",
                ) || undefined;
              wait(true);
              try {
                const data = { ...form };
                for (const [key, , type] of spec)
                  if (type === "array" && typeof data[key] === "string")
                    data[key] = data[key].split(/[,，\s]+/).filter(Boolean);
                if (page === "monitors")
                  data.expiry = new Date(
                    (data.local ?? dateInput(data.expiry)) + "+08:00",
                  ).toISOString();
                await save(
                  form.name || "m" + crypto.randomUUID().replaceAll("-", ""),
                  data,
                  start,
                );
              } catch (e) {
                fail((e as Error).message);
              } finally {
                wait(false);
              }
            }}
          >
            {task && step === 0 && !bound && (
              <label className="grid gap-1.5">
                证书来源
                <select
                  value={mode}
                  onChange={(e) => {
                    const m = e.target.value;
                    setMode(m);
                    set({ ...form, domains: "", order_id: "" });
                    if (m === "existing") fetchOptions(form.account);
                  }}
                >
                  <option value="new">申请新证书</option>
                  <option value="existing">从账号选择已有证书</option>
                  <option value="input">手动绑定已有订单</option>
                </select>
              </label>
            )}
            {task && step === 2 && (
              <div className="rounded-lg bg-slate-50 p-4 grid gap-2 break-all">
                <b>{domains.join(", ")}</b>
                <span className="text-slate-600">
                  {form.account} ·{" "}
                  {db.progress[id]?.id || form.order_id || "新申请 ECC 证书"}
                </span>
                <span>
                  {form.servers.join("、")} ·{" "}
                  {form.reloadNginx ? form.reloadCommand : "不重载 Nginx"}
                </span>
                <code className="text-xs">{form.deployPath}</code>
              </div>
            )}
            {spec.map(([key, label, t, placeholder]) => {
              if (task && !groups[step].includes(key)) return null;
              if (
                task &&
                !form.enabled &&
                ["renewDays", "autoDeploy"].includes(key)
              )
                return null;
              const privateKey = key === "credential" && form.mode === "key";
              const val = form[key] ?? "";
              const secret = t === "password";
              const attrs = {
                required:
                  !(id && secret) && (key !== "order_id" || mode === "input"),
                disabled: !!id && key === "name",
                placeholder: id && secret ? "留空不修改" : placeholder,
                value: Array.isArray(val) ? val.join(", ") : val,
                onChange: (e: any) => change(key, e.target.value),
              };
              if (key === "domains") {
                const options = Object.entries<Row>(catalog?.orders || {});
                return (
                  <div className="grid gap-2 min-w-0" key={key}>
                    <span>证书域名</span>
                    {manual ? (
                      <>
                        <input
                          aria-label="证书域名"
                          {...attrs}
                          disabled={bound}
                        />
                        <small className="text-slate-500">
                          {bound
                            ? "已绑定订单 " + db.progress[id].id
                            : mode === "new"
                              ? "直接输入新域名，多个用逗号分隔。系统会匹配阿里云 DNS 区域并添加验证 TXT。"
                              : "请填写该订单的全部域名。"}
                        </small>
                      </>
                    ) : (
                      <>
                        <select
                          required
                          aria-label="已有证书域名"
                          className="w-full"
                          value={form.order_id || ""}
                          disabled={getting || !form.account}
                          onChange={(e) => {
                            const oid = e.target.value;
                            set({
                              ...form,
                              domains: catalog?.orders?.[oid]?.domains || [],
                              order_id: oid,
                            });
                          }}
                        >
                          <option value="">
                            {!form.account
                              ? "请先选择来此加密账号"
                              : getting
                                ? "正在获取证书…"
                                : options.length
                                  ? "选择证书并绑定订单"
                                  : "暂无证书，可手动输入"}
                          </option>
                          {options.map(([oid, o]) => (
                            <option key={oid} value={oid}>
                              {o.domains.join(", ")} · {oid} · {o.state}
                            </option>
                          ))}
                        </select>
                        {form.order_id && (
                          <p className="text-xs break-all text-slate-600">
                            {form.domains.join(", ")} · 订单 {form.order_id}
                          </p>
                        )}
                        <span className="text-xs text-slate-500">
                          按账号缓存 30 分钟，订单验证状态实时查询。
                        </span>
                        {catalog?.error && !getting && (
                          <p role="alert">
                            {catalog.error}。已有选项来自上次成功同步。
                          </p>
                        )}
                      </>
                    )}
                  </div>
                );
              }
              if (key === "reloadCommand" && !form.reloadNginx) return null;
              if (key === "order_id" && (mode !== "input" || bound))
                return null;
              if (t === "check")
                return (
                  <label key={key} className="flex items-center gap-2">
                    <input
                      type="checkbox"
                      disabled={key === "autoDeploy" && !form.enabled}
                      checked={!!val}
                      onChange={(e) => change(key, e.target.checked)}
                    />
                    {label}
                  </label>
                );
              if (t === "servers")
                return (
                  <fieldset key={key}>
                    <legend>{label}</legend>
                    <div className="flex flex-wrap gap-3 mt-2">
                      {Object.keys(db.servers).map((s) => (
                        <label key={s}>
                          <input
                            type="checkbox"
                            checked={val.includes(s)}
                            onChange={(e) =>
                              change(
                                key,
                                e.target.checked
                                  ? [...(val || []), s]
                                  : val.filter((x: string) => x !== s),
                              )
                            }
                          />{" "}
                          {s}
                        </label>
                      ))}
                      {!Object.keys(db.servers).length &&
                        "请先添加 Nginx 服务器"}
                    </div>
                  </fieldset>
                );
              return (
                <label key={key} className="grid gap-1.5">
                  {task && key === "name"
                    ? "任务名称"
                    : key === "order_id"
                      ? "已有订单 ID"
                      : privateKey
                        ? "SSH 私钥（无口令）"
                        : label}
                  {privateKey ? (
                    <textarea {...attrs} rows={5} spellCheck={false} />
                  ) : t === "accounts" ? (
                    <select
                      {...attrs}
                      disabled={loading || bound}
                      onChange={(e) => {
                        const account = e.target.value;
                        set({ ...form, account, domains: "", order_id: "" });
                        if (!manual) fetchOptions(account);
                      }}
                    >
                      <option value="">请选择账号</option>
                      {Object.keys(db.accounts).map((a) => (
                        <option key={a}>{a}</option>
                      ))}
                    </select>
                  ) : t === "mode" ? (
                    <select {...attrs}>
                      <option value="password">密码</option>
                      <option value="key">私钥</option>
                    </select>
                  ) : t === "datetime-local" ? (
                    <input
                      type={t}
                      step="1"
                      required
                      value={form.local ?? dateInput(val)}
                      onChange={(e) => change("local", e.target.value)}
                    />
                  ) : (
                    <input
                      {...attrs}
                      type={t === "array" ? "text" : t || "text"}
                      autoComplete={secret ? "new-password" : "off"}
                      min={key === "days" ? 0 : 1}
                      max={key === "days" ? 999 : key === "port" ? 65535 : 99}
                      pattern={
                        key === "name"
                          ? "[A-Za-z0-9][A-Za-z0-9_\\-]{0,47}"
                          : undefined
                      }
                    />
                  )}
                  {key === "reloadCommand" && (
                    <span className="text-xs text-slate-500">
                      先执行 nginx -t。支持 systemctl reload nginx、service
                      nginx reload、nginx -s reload 和
                      /usr/local/nginx/sbin/nginx -s reload。可加 sudo
                      -n，不支持拼接多条命令。
                    </span>
                  )}
                  {key === "deployPath" && (
                    <span className="text-xs text-slate-500">
                      通过 SCP 上传 fullchain.pem 和 privkey.pem。SSH
                      用户需有目录写权限，无需安装接收脚本。
                    </span>
                  )}
                  {key === "fingerprint" && (
                    <span className="text-xs text-slate-500 leading-relaxed">
                      在服务器可信控制台执行以下命令，复制输出中 SHA256:
                      开头的完整一段。
                      <code className="block break-all select-all mt-1 bg-slate-50 rounded p-2">
                        ssh-keygen -lf /etc/ssh/ssh_host_ed25519_key.pub -E
                        sha256
                      </code>
                      如使用 RSA 主机密钥，请改用 ssh_host_rsa_key.pub。
                    </span>
                  )}
                </label>
              );
            })}
            {task && step === 0 && !!domains.length && (
              <div className="p-3 bg-slate-50 rounded-lg text-xs grid gap-1 break-all">
                <b>DNS 验证区域</b>
                {domains.map((d: string, i: number) => (
                  <p
                    key={i}
                    className={matches[i] ? "text-teal-800" : "text-amber-800"}
                  >
                    {d} →{" "}
                    {matches[i]
                      ? matches[i].cloud + " / " + matches[i].zone
                      : "未匹配，请先同步阿里云 DNS"}
                  </p>
                ))}
              </div>
            )}
            {task && step === 2 && (
              <p className="text-xs text-slate-600">
                {form.autoPoll
                  ? "待处理订单最多自动跟进 24 小时。"
                  : "自动查询已关闭，请在任务卡上手动继续验证。"}
                {form.enabled
                  ? " 每日 05:10 会检查是否需要申请或续签。"
                  : " 未开启每日定时任务。"}
              </p>
            )}
            {error && <p role="alert">{error}</p>}
            <div className="flex gap-2 justify-end pt-2 flex-wrap">
              {task && step > 0 ? (
                <button
                  className="btn mr-auto"
                  disabled={busy}
                  type="button"
                  onClick={() => {
                    fail("");
                    stepTo(step - 1);
                  }}
                >
                  上一步
                </button>
              ) : (
                <Dialog.Close className="btn" type="button">
                  取消
                </Dialog.Close>
              )}
              <button
                className={task && step === 2 && !id ? "btn" : "primary"}
                disabled={
                  busy ||
                  (page === "certs" &&
                    (getting || !!db.running || (!manual && !form.order_id)))
                }
              >
                {task && step < 2
                  ? "下一步"
                  : page === "clouds"
                    ? busy
                      ? "正在校验并同步"
                      : "校验并保存"
                    : busy
                      ? "正在保存"
                      : task && !id
                        ? "仅保存"
                        : "保存配置"}
              </button>
              {task && step === 2 && !id && (
                <button
                  type="submit"
                  value={form.order_id ? "inspect" : "issueDeploy"}
                  disabled={busy || !!db.running}
                  className="primary"
                >
                  {form.order_id ? "保存并查看订单" : "保存并确认申请"}
                </button>
              )}
            </div>
          </form>
        </Dialog.Content>
      </Dialog.Portal>
    </Dialog.Root>
  );
}
