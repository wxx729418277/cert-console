import { createRoot } from "react-dom/client";
import { useEffect, useState } from "react";
import { ShieldCheck, LogOut, LockKeyhole } from "lucide-react";
import { Dashboard } from "./pages/Dashboard";
import { cn, pages, type Page, type Row } from "./model";
import "./style.css";
let token = "";
async function request(
  path: string,
  method = "GET",
  body?: Row | URLSearchParams,
) {
  const form = body instanceof URLSearchParams;
  const res = await fetch(path, {
    method,
    headers: {
      "X-CSRF-TOKEN": token,
      ...(form ? {} : { "Content-Type": "application/json" }),
    },
    body: form ? body : JSON.stringify(body),
  });
  if (!res.ok) {
    if ((res.status === 401 || res.status === 403) && path != "/login")
      location.reload();
    throw Error(
      (await res.json().catch(() => null))?.message ||
        (path === "/login"
          ? "登录失败，请检查密码"
          : "请求失败，请查看服务状态"),
    );
  }
  const s = await res.text();
  return s ? JSON.parse(s) : null;
}
function App() {
  const [db, set] = useState<Row | null>(null),
    [ready, init] = useState(false),
    [page, go] = useState<Page>("monitors"),
    [error, fail] = useState("");
  async function refresh() {
    set(await request("/api/console"));
  }
  async function session() {
    const r = await request("/api/session");
    token = r.csrf;
    if (r.authenticated) await refresh();
    init(true);
  }
  useEffect(() => {
    session().catch((e) => fail(e.message));
  }, []);
  useEffect(() => {
    if (!db) return;
    const timer = setInterval(
      () => refresh().catch((e) => fail(e.message)),
      db.running ? 1800 : 30000,
    );
    return () => clearInterval(timer);
  }, [db?.running]);
  const logo = (
    <div className="flex items-center gap-2.5 text-lg font-bold">
      <span className="bg-teal-700 p-2 rounded-xl text-white">
        <ShieldCheck size={22} />
      </span>
      Cert Console
    </div>
  );
  if (!db)
    return (
      <main className="min-h-dvh grid place-items-center px-5">
        <form
          className="bg-white rounded-2xl border border-slate-200 p-8 w-full max-w-sm shadow-sm grid gap-5"
          onSubmit={async (e) => {
            e.preventDefault();
            try {
              fail("");
              await request(
                "/login",
                "POST",
                new URLSearchParams({
                  username: "admin",
                  password: String(
                    new FormData(e.currentTarget).get("password"),
                  ),
                }),
              );
              await session();
            } catch (e) {
              fail((e as Error).message);
            }
          }}
        >
          {logo}
          <h1 className="text-xl font-semibold mt-3">登录证书管理台</h1>
          <label className="grid gap-2">
            管理员密码
            <input
              name="password"
              type="password"
              autoComplete="current-password"
              required
            />
          </label>
          {error && <p role="alert">{error}</p>}
          <button disabled={!ready} className="primary">
            <LockKeyhole size={16} />
            登录
          </button>
        </form>
      </main>
    );
  return (
    <div className="lg:flex min-h-dvh">
      <aside className="bg-white border-r border-slate-200 p-5 lg:w-60 shrink-0 flex flex-col gap-6">
        <div className="flex justify-between">
          {logo}
          <button
            className="lg:hidden"
            aria-label="退出"
            onClick={async () => {
              await request("/logout", "POST");
              location.reload();
            }}
          >
            <LogOut size={18} />
          </button>
        </div>
        <nav className="flex lg:grid gap-1 overflow-x-auto">
          {(Object.keys(pages) as Page[]).map((k) => {
            const [Icon, label] = pages[k];
            return (
              <div key={k}>
                {["monitors", "accounts", "history"].includes(k) && (
                  <p className="hidden lg:block mt-5 mb-2 px-3 text-xs text-slate-500">
                    {
                      {
                        monitors: "证书管理",
                        accounts: "资源配置",
                        history: "系统",
                      }[k as string]
                    }
                  </p>
                )}
                <button
                  className={cn(
                    "flex w-full items-center gap-3 p-3 rounded-lg hover:bg-slate-50 whitespace-nowrap",
                    page === k &&
                      "text-teal-800 font-semibold bg-teal-50 hover:bg-teal-50",
                  )}
                  onClick={() => go(k)}
                >
                  <Icon size={18} />
                  {label}
                </button>
              </div>
            );
          })}
        </nav>
        <div className="mt-auto hidden lg:flex gap-3 items-center border-t border-slate-100 pt-5">
          <div className="size-9 grid place-items-center rounded-full bg-slate-100 font-bold">
            A
          </div>
          管理员
          <button
            aria-label="退出登录"
            className="ml-auto"
            onClick={async () => {
              await request("/logout", "POST");
              location.reload();
            }}
          >
            <LogOut size={17} />
          </button>
        </div>
      </aside>
      <main className="flex-1 min-w-0 px-4 py-6 md:p-10 max-w-400 mx-auto">
        {error && <p role="alert">{error}</p>}
        <Dashboard
          key={page}
          page={page}
          db={db}
          refresh={refresh}
          request={request}
          go={go}
        />
      </main>
    </div>
  );
}
createRoot(document.getElementById("root")!).render(<App />);
