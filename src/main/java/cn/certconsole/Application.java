package cn.certconsole;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@EnableScheduling
@SpringBootApplication
public class Application {
  /** 启动单实例管理台。 */
  public static void main(String[] args) {
    SpringApplication.run(Application.class, args);
  }
}
