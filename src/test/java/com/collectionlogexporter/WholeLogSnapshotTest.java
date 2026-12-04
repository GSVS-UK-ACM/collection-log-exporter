package com.collectionlogexporter;

import org.junit.Test;

import static com.collectionlogexporter.WholeLogSnapshot.Result.COMPLETE;
import static com.collectionlogexporter.WholeLogSnapshot.Result.EMPTY_TIMEOUT;
import static com.collectionlogexporter.WholeLogSnapshot.Result.INCOMPLETE;
import static com.collectionlogexporter.WholeLogSnapshot.Result.WAITING;
import static org.junit.Assert.assertEquals;

public class WholeLogSnapshotTest
{
	private final WholeLogSnapshot snapshot = new WholeLogSnapshot();

	@Test
	public void waitingWithoutSearchNeverCompletes()
	{
		snapshot.record(1001, 1, 1);
		assertEquals(WAITING, snapshot.result(1000));
	}

	@Test
	public void emptyTimeoutIsNotAValidSnapshot()
	{
		snapshot.beginSearch(10, 2);
		assertEquals(WAITING, snapshot.result(18));
		assertEquals(EMPTY_TIMEOUT, snapshot.result(19));
	}

	@Test
	public void officialZeroIsNotProofOfAnEmptyResponse()
	{
		snapshot.beginSearch(10, 0);
		assertEquals(EMPTY_TIMEOUT, snapshot.result(19));
	}

	@Test
	public void invalidItemsDoNotValidateOrExtendTheTimeout()
	{
		snapshot.beginSearch(10, 1);
		snapshot.record(-1, 1, 17);
		snapshot.record(0, 1, 17);
		snapshot.record(1001, 0, 17);
		snapshot.record(1001, -1, 17);
		assertEquals(EMPTY_TIMEOUT, snapshot.result(19));
	}

	@Test
	public void partialAndDuplicateItemsCannotSatisfyTheOfficialCount()
	{
		snapshot.beginSearch(10, 2);
		snapshot.record(1001, 1, 11);
		snapshot.record(1001, 20, 12);
		assertEquals(INCOMPLETE, snapshot.result(16));
	}

	@Test
	public void completeFreshResponseMustSettleAfterTheLastItem()
	{
		snapshot.beginSearch(10, 2);
		snapshot.record(1001, 1, 11);
		snapshot.record(1002, 1, 14);
		assertEquals(WAITING, snapshot.result(17));
		assertEquals(COMPLETE, snapshot.result(18));
	}

	@Test
	public void allowsVariantIdsAboveTheOfficialCount()
	{
		snapshot.beginSearch(10, 2);
		snapshot.record(1001, 1, 11);
		snapshot.record(1002, 1, 11);
		snapshot.record(1003, 1, 11);
		assertEquals(COMPLETE, snapshot.result(15));
	}

	@Test
	public void missingOfficialProgressFailsClosed()
	{
		snapshot.beginSearch(10, -1);
		snapshot.record(1001, 1, 11);
		assertEquals(INCOMPLETE, snapshot.result(15));
	}

	@Test
	public void retryCannotReuseThePreviousResponsesItems()
	{
		snapshot.beginSearch(10, 2);
		snapshot.record(1001, 1, 11);
		snapshot.beginSearch(12, 2);
		snapshot.record(1002, 1, 13);
		assertEquals(INCOMPLETE, snapshot.result(17));
	}

	@Test
	public void resetRevokesCaptureEvidence()
	{
		snapshot.beginSearch(10, 1);
		snapshot.record(1001, 1, 11);
		snapshot.reset();
		assertEquals(WAITING, snapshot.result(15));
	}
}
