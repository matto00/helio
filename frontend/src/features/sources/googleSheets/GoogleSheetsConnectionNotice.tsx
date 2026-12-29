// HEL-2293: what the page of a Google Sheets source says about the grant it reads through. A Sheets source is a REST source on a Sheets
// Connector; any other REST source shows nothing and asks nothing.

import { useEffect, useState } from "react";

import { useAppDispatch, useAppSelector } from "../../../hooks/reduxHooks";
import { fetchConnectors } from "../../connectors/state/connectorsSlice";
import { useRestSourceKind } from "../editSettings/useRestSourceKind";
import { onSourceRead, type SourceReadFailure } from "../hooks/sourceReadFailures";
import {
  GrantConnectionNotice,
  type GrantNoticeProvider,
} from "../oauthGrant/GrantConnectionNotice";
import type { DataSource } from "../types/dataSource";
import { GOOGLE_SHEETS_GRANT_API } from "./googleSheetsGrantApi";
import type { GoogleSheetsGrantStatus } from "./googleSheetsGrantService";
import { saveSheetsSourcePageRecord } from "./googleSheetsReturnState";

const SHEETS_NOTICE: GrantNoticeProvider<GoogleSheetsGrantStatus> = {
  api: GOOGLE_SHEETS_GRANT_API,
  flag: "googleSheets",
  product: "Google Sheets",
  problemFor: (grant, readMessage) => {
    if (!grant.connected) {
      return {
        action: "Connect Google Sheets",
        text: "Google Sheets is not connected, so this source can't be read. Connect Google Sheets to read it again.",
      };
    }
    // Offered exactly when the server's text beside it says to: `GoogleSheetsMessages.Reconnect` and `NoAccess` hold these words and no other
    // text does (`GoogleSheetsMessagesSpec` pins that). Reconnecting cures no other failure.
    if (!readMessage?.includes("reconnect Google Sheets")) return null;
    return {
      action: "Reconnect Google Sheets",
      text: "If the connected Google account can't open this sheet, reconnect Google Sheets with an account that can. Helio keeps one Google account, so all your Google Sheets sources then use it.",
    };
  },
  stillConnected: (grant) => (grant.connected ? "Google Sheets is still connected." : null),
  saveReturn: saveSheetsSourcePageRecord,
};

interface GoogleSheetsConnectionNoticeProps {
  source: Extract<DataSource, { type: "rest_api" }>;
}

export function GoogleSheetsConnectionNotice({ source }: GoogleSheetsConnectionNoticeProps) {
  const dispatch = useAppDispatch();
  const connectorsStatus = useAppSelector((state) => state.connectors.status);
  useEffect(() => {
    if (connectorsStatus === "idle") void dispatch(fetchConnectors());
  }, [connectorsStatus, dispatch]);
  // Listened for from the page's mount: a read can fail before the Connector list has arrived, when there is no notice below to hear it.
  const [lastRead, setLastRead] = useState<SourceReadFailure | null>(null);
  useEffect(() => onSourceRead(source.id, setLastRead), [source.id]);
  if (useRestSourceKind(source) !== "sheets") return null;
  return (
    <GrantConnectionNotice
      source={source}
      provider={SHEETS_NOTICE}
      initialReadMessage={lastRead?.message}
    />
  );
}
