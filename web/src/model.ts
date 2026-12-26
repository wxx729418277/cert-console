import {
  Activity,
  KeyRound,
  Cloud,
  Server,
  Files,
  History,
} from "lucide-react";
import clsx from "clsx";
import { twMerge } from "tailwind-merge";
export const cn = (...args: Parameters<typeof clsx>) => twMerge(clsx(...args));
export const pages = {
  monitors: [Activity, "证书监控", "添加域名"],
  certs: [Files, "签发与部署", "创建任务"],
  accounts: [KeyRound, "来此加密", "添加账号"],
  clouds: [Cloud, "阿里云 DNS", "添加账号"],
  servers: [Server, "Nginx 服务器", "添加服务器"],
  history: [History, "执行记录", ""],
} as const;
export type Page = keyof typeof pages;
export type Row = Record<string, any>;
export const labels: Row = {
  dnsSync: "测试并同步",
  dnsWrite: "测试写入",
  probe: "在线检测",
  issueDeploy: "申请并部署",
  run: "仅申请证书",
  resume: "继续验证",
  resumeDeploy: "继续验证并部署",
  renew: "重新申请",
  renewDeploy: "重新申请并部署",
  inspect: "手动检查",
  poll: "自动跟进订单",
  deploy: "部署",
  list: "同步证书",
  membership: "刷新会员",
  test: "测试连接",
  auto: "自动管理",
};
export const fmt = (v: string) =>
  v
    ? new Date(v).toLocaleString("zh-CN", {
        hour12: false,
        timeZone: "Asia/Shanghai",
      })
    : "—";
export const dateInput = (v: string) =>
  v
    ? new Date(new Date(v).getTime() + 28800000).toISOString().slice(0, 19)
    : "";
export const remaining = (r: Row, now: number) =>
  Math.ceil(
    (Date.parse(r.online && r.actual ? r.actual : r.expiry) - now) / 86400000,
  );
export const status = (r: Row, now: number) =>
  r.enabled === false
    ? "已关闭"
    : !Number.isFinite(remaining(r, now))
      ? "暂无日期"
      : remaining(r, now) <= 0
        ? "已过期"
        : remaining(r, now) <= Number(r.days)
          ? "即将到期"
          : "正常";
export const defaults: Row = {
  monitors: { days: "30", online: false },
  certs: {
    autoPoll: false,
    reloadNginx: false,
    reloadCommand: "systemctl reload nginx",
    enabled: false,
    autoDeploy: false,
    renewDays: "20",
    order_id: "",
  },
  servers: { port: "22", mode: "password" },
};
export const fields: Record<string, string[][]> = {
  monitors: [
    ["domain", "监控域名", "text", "www.example.com"],
    ["expiry", "到期时间（北京时间）", "datetime-local"],
    ["days", "提前提醒天数", "number"],
    ["online", "每天 07:00 和 19:00 读取线上证书", "check"],
  ],
  accounts: [
    ["user", "注册邮箱或手机号"],
    ["token", "API Token", "password"],
  ],
  clouds: [
    ["ak", "AccessKey ID", "password"],
    ["sk", "AccessKey Secret", "password"],
  ],
  servers: [
    ["host", "主机地址"],
    ["port", "SSH 端口", "number"],
    ["user", "SSH 用户"],
    ["fingerprint", "主机指纹", "text", "SHA256:…"],
    ["mode", "登录方式", "mode"],
    ["credential", "登录密码", "password"],
  ],
  certs: [
    ["account", "来此加密账号", "accounts"],
    ["domains", "证书域名", "array", "example.com, *.example.com"],
    ["servers", "目标服务器", "servers"],
    ["deployPath", "证书部署目录", "text", "/etc/nginx/ssl/shop"],
    ["reloadNginx", "部署后检查配置并重载 Nginx", "check"],
    ["reloadCommand", "Nginx 重载命令", "text", "systemctl reload nginx"],
    ["order_id", "已有订单 ID（选填）"],
    ["renewDays", "提前续签天数", "number"],
    ["autoPoll", "自动跟进订单，直至签发或超时", "check"],
    ["enabled", "每天 05:10 自动申请或续签", "check"],
    ["autoDeploy", "定时任务签发后自动部署", "check"],
  ],
};
