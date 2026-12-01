## ADDED Requirements

### Requirement: The web add-source form can configure paging

The web client's add-source REST form SHALL offer an optional pagination section. In it the user chooses no paging
or one of the styles `link`, `next_url`, `cursor`, `page` or `offset`, fills that style's parameters, and optionally
sets `maxRequests`. The form SHALL show only the chosen style's parameters. The user SHALL be able to change the
style and clear the section (back to no paging) at any point before the source is created. Editing an existing
source's paging is out of scope, because no REST config update route exists.

The config the form sends on infer, test and create SHALL carry `pagination` only when a style is chosen. It SHALL
hold `style`, that style's required parameters, and only the optional parameters (`maxRequests` included) the user
filled. String values are sent trimmed. With no style chosen, the config SHALL carry no `pagination` key at all. A
style-specific parameter the user filled for a previously chosen style SHALL never be sent under a different style.
`maxRequests` belongs to the whole section, not to a style: it survives a switch between two styles, and choosing
no paging clears it along with everything else.

#### Scenario: A configured style reaches the create request exactly
- **WHEN** the user chooses `cursor`, enters `meta.next` as the cursor path and `after` as the cursor parameter, leaves
  max requests empty and creates the source
- **THEN** the create request's config carries `pagination: {style: "cursor", cursorPath: "meta.next", cursorParam: "after"}`
  and nothing else under `pagination`, and the stored source config holds that same object

#### Scenario: No paging sends no pagination key
- **WHEN** the user never opens the pagination section, or chooses a style and then clears it, and creates the source
- **THEN** the create request's config has no `pagination` key, and the stored source config has none either

#### Scenario: Changing style drops the previous style's parameters
- **WHEN** the user chooses `offset` with limit `50`, then switches to `link` and creates the source
- **THEN** the request carries `pagination: {style: "link"}` with no `limit`

#### Scenario: Max requests survives a style switch and is cleared by no paging
- **WHEN** the user chooses `offset` with limit `50` and max requests `30`, then switches to `link`
- **THEN** the request carries `pagination: {style: "link", maxRequests: 30}`
- **WHEN** the user instead chooses no paging and then `link` again
- **THEN** the max requests field is empty and the request carries `pagination: {style: "link"}`

### Requirement: The add-source form validates paging as the server does

The form SHALL reject, before any request is sent, exactly the paging configs the server's paging parser rejects:
a missing required parameter (`nextUrlPath`; `cursorPath` and `cursorParam`; `limit`), a string parameter that is
empty after trimming, and an integer outside its bounds or not a whole number (`maxRequests` 1 to 100, `startPage`
0 to 1000000, `pageSize` 1 to 10000, `limit` 1 to 10000). Each error SHALL be shown on the offending field. Every
config the form accepts SHALL be one the server's parser accepts. The bounds SHALL come from one client source that
a test pins to the server's limits and the JSON schema. The form MAY also refuse integer text that is not plain
decimal (for example `1e2`, `2.0` or `0x10`) even though the server would accept the number it parses to.

#### Scenario: An out-of-range max requests is refused in the form
- **WHEN** the user enters `0` or `101` as max requests, or `2.5`, and tries to preview or create
- **THEN** no request is sent and the max requests field shows an error stating the 1 to 100 range

#### Scenario: A required parameter is enforced
- **WHEN** the user chooses `offset` and leaves limit empty, or chooses `next_url` and enters only spaces as the path
- **THEN** no request is sent and that field shows a required error

#### Scenario: Client and server agree on every fixture case
- **WHEN** each case of the shared paging fixture is run through the client's validator/composer and the server's parser
- **THEN** both accept or both reject it, and for an accepted case the server writes back exactly the object the
  client sent
