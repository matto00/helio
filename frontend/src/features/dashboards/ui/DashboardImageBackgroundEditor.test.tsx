import { fireEvent, render, screen, waitFor } from "@testing-library/react";

import { uploadPanelImage } from "../../panels/services/panelService";
import {
  DashboardImageBackgroundEditor,
  IMAGE_OWNER_ONLY_COPY,
} from "./DashboardImageBackgroundEditor";

jest.mock("../../panels/services/panelService", () => ({ uploadPanelImage: jest.fn() }));

const ID = "3f2b8c1e-5a47-4d1e-9c0a-7b6e2d1f4a90";

describe("DashboardImageBackgroundEditor", () => {
  beforeEach(() => jest.clearAllMocks());

  it("uploads a file and reports the new upload id, keeping the fit", async () => {
    (uploadPanelImage as jest.Mock).mockResolvedValue({ id: ID, url: `/api/uploads/image/${ID}` });
    const onChange = jest.fn();
    render(
      <DashboardImageBackgroundEditor
        draft={{ uploadId: null, fit: "contain" }}
        onChange={onChange}
        canUpload
      />,
    );
    const file = new File(["x"], "bg.png", { type: "image/png" });
    fireEvent.change(screen.getByLabelText("Upload background image"), {
      target: { files: [file] },
    });
    await waitFor(() => expect(onChange).toHaveBeenCalledWith({ uploadId: ID, fit: "contain" }));
  });

  it("shows an upload error and leaves the draft alone", async () => {
    (uploadPanelImage as jest.Mock).mockRejectedValue(new Error("nope"));
    const onChange = jest.fn();
    render(
      <DashboardImageBackgroundEditor
        draft={{ uploadId: ID, fit: "cover" }}
        onChange={onChange}
        canUpload
      />,
    );
    const file = new File(["x"], "bg.png", { type: "image/png" });
    fireEvent.change(screen.getByLabelText("Upload background image"), {
      target: { files: [file] },
    });
    expect(await screen.findByText(/Upload failed/)).toBeInTheDocument();
    expect(onChange).not.toHaveBeenCalled();
  });

  it("previews the stored image and switches Cover / Contain", () => {
    const onChange = jest.fn();
    render(
      <DashboardImageBackgroundEditor
        draft={{ uploadId: ID, fit: "cover" }}
        onChange={onChange}
        canUpload
      />,
    );
    expect(screen.getByAltText("Background preview")).toHaveAttribute(
      "src",
      `/api/uploads/image/${ID}`,
    );
    fireEvent.click(screen.getByRole("radio", { name: "Contain" }));
    expect(onChange).toHaveBeenCalledWith({ uploadId: ID, fit: "contain" });
  });

  it("replaces the upload control with the owner-only line for an editor grantee", () => {
    render(
      <DashboardImageBackgroundEditor
        draft={{ uploadId: ID, fit: "cover" }}
        onChange={jest.fn()}
        canUpload={false}
      />,
    );
    expect(screen.getByText(IMAGE_OWNER_ONLY_COPY)).toBeInTheDocument();
    expect(screen.queryByLabelText("Upload background image")).toBeNull();
  });
});
