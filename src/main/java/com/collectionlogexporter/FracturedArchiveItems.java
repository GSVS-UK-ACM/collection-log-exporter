package com.collectionlogexporter;

import net.runelite.api.gameval.ItemID;

final class FracturedArchiveItems
{
	private FracturedArchiveItems()
	{
	}

	static boolean isElementalFragment(int itemId)
	{
		switch (itemId)
		{
			case ItemID.TFA_MOTE_AIR:
			case ItemID.TFA_MOTE_FIRE:
			case ItemID.TFA_MOTE_EARTH:
			case ItemID.TFA_MOTE_WATER:
				return true;
			default:
				return false;
		}
	}

	static boolean isLivingRecord(int itemId)
	{
		switch (itemId)
		{
			case ItemID.TFA_CAPE_T1:
			case ItemID.TFA_CAPE_T2:
			case ItemID.TFA_CAPE_T3:
			case ItemID.TFA_CAPE_T4:
			case ItemID.TFA_CAPE_T5:
				return true;
			default:
				return false;
		}
	}
}
