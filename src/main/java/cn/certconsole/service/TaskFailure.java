package cn.certconsole.service;

final class TaskFailure extends IllegalArgumentException {
  /** 只接受不包含任何凭据的业务提示。 */
  TaskFailure(String message) {
    super(message);
  }
}
