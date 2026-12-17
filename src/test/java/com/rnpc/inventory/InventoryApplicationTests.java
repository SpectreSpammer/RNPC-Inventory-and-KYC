package com.rnpc.inventory;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

// The expiry job writes to the database on startup; a context test must not trigger that.
@SpringBootTest(properties = "app.appointment-expiry.enabled=false")
class InventoryApplicationTests {

	@Test
	void contextLoads() {
	}

}
