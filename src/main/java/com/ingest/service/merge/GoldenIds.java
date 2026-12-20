package com.ingest.service.merge;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.UUID;

/**
 * golden_id = UUIDv5(tenant, lowest source key in the cluster). It depends only on the
 * final data, never on load order, so replays and shuffled loads give the same ids.
 * It changes only if a record with a lower key joins the cluster.
 */
public final class GoldenIds {

	/** Fixed namespace for this service's golden ids. Never change it. */
	private static final UUID NAMESPACE = UUID.fromString("6f1c3a52-6d1e-4b8e-9a63-2f0d5c4e7b10");

	private GoldenIds() {
	}

	public static UUID of(UUID tenantId, SourceKey anchor) {
		return v5(NAMESPACE, tenantId + "|" + anchor.source() + "|" + anchor.mbrId());
	}

	static UUID v5(UUID namespace, String name) {
		try {
			MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
			sha1.update(ByteBuffer.allocate(16)
				.putLong(namespace.getMostSignificantBits())
				.putLong(namespace.getLeastSignificantBits())
				.array());
			byte[] hash = sha1.digest(name.getBytes(StandardCharsets.UTF_8));
			hash[6] = (byte) ((hash[6] & 0x0f) | 0x50);
			hash[8] = (byte) ((hash[8] & 0x3f) | 0x80);
			ByteBuffer buf = ByteBuffer.wrap(hash, 0, 16);
			return new UUID(buf.getLong(), buf.getLong());
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("SHA-1 not available", ex);
		}
	}

}
