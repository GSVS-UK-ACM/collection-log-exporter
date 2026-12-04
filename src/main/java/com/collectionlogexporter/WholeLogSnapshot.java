package com.collectionlogexporter;

import java.util.HashSet;
import java.util.Set;

/**
 * Evidence for one Collection Log Search response, separate from retained ownership.
 * Only a Search action starts the clock. Silence can fail a request, never
 * validate it. All methods are called on the client thread.
 */
final class WholeLogSnapshot
{
	private static final int EMPTY_RESPONSE_WAIT_TICKS = 8;
	private static final int TRANSMIT_SETTLE_TICKS = 3;

	enum Result
	{
		WAITING,
		COMPLETE,
		EMPTY_TIMEOUT,
		INCOMPLETE
	}

	private final Set<Integer> received = new HashSet<>();
	private boolean active;
	private int startTick = -1;
	private int lastTransmitTick = -1;
	private int expectedOwned = -1;

	void beginSearch(int tick, int officialObtained)
	{
		reset();
		active = true;
		startTick = tick;
		expectedOwned = officialObtained;
	}

	void record(int itemId, int quantity, int tick)
	{
		if (!active || itemId <= 0 || quantity <= 0)
		{
			return;
		}
		received.add(itemId);
		lastTransmitTick = tick;
	}

	boolean isActive()
	{
		return active;
	}

	Result result(int tick)
	{
		if (!active)
		{
			return Result.WAITING;
		}
		if (lastTransmitTick < 0)
		{
			return tick > startTick + EMPTY_RESPONSE_WAIT_TICKS
				? Result.EMPTY_TIMEOUT : Result.WAITING;
		}
		if (tick <= lastTransmitTick + TRANSMIT_SETTLE_TICKS)
		{
			return Result.WAITING;
		}

		// Cache variants/shared views can produce more item IDs than the official
		// slot count, so this is a floor, not an equality check. Cached ownership
		// is deliberately excluded. A partial response cannot borrow old slots.
		// Without positive response evidence, even an official zero stays locked.
		return expectedOwned > 0 && received.size() >= expectedOwned
			? Result.COMPLETE : Result.INCOMPLETE;
	}

	void reset()
	{
		active = false;
		received.clear();
		startTick = -1;
		lastTransmitTick = -1;
		expectedOwned = -1;
	}
}
