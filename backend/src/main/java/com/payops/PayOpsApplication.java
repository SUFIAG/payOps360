package com.payops;

import com.payops.bootstrap.ProfileGuard;
import com.payops.shared.adapter.persistence.DatabaseMigration;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
@ConfigurationPropertiesScan
public class PayOpsApplication {

    public static void main(String[] args) {
        if (args.length > 0 && "migrate".equals(args[0])) {
            // Separate migration task: Flyway only, no application context (see DatabaseMigration).
            System.exit(DatabaseMigration.run(System.getenv()));
        }
        SpringApplication application = new SpringApplication(PayOpsApplication.class);
        application.addListeners(new ProfileGuard());
        application.run(args);
    }
}
