// Body of the `jest.mock` factory of `assistantConversationsSlice*.test.ts`, moved verbatim; each part keeps its own
// one-line `jest.mock(<path>, () => require(<this file>).xMock())` call.
export function assistantConversationsServiceMock() {
  return {
    listConversations: jest.fn(),
    getConversation: jest.fn(),
    updateConversation: jest.fn(),
    converse: jest.fn(),
  };
}
