package com.ingest.service;

/** Throwaway keys used only by tests against a throwaway container. Not secrets. */
final class TestKeys {

	static final String A_INGEST = "test-a-ingest-0000000000000000000000";
	static final String A_READER = "test-a-reader-0000000000000000000000";
	static final String A_ADMIN = "test-a-admin-00000000000000000000000";
	static final String B_READER = "test-b-reader-0000000000000000000000";

	static final String BOOTSTRAP = "app.bootstrap-keys=" + "tenant-a:ingest:" + A_INGEST + ";tenant-a:reader:"
			+ A_READER + ";tenant-a:admin:" + A_ADMIN + ";tenant-b:reader:" + B_READER;

	private TestKeys() {
	}

}
