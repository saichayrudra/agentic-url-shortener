# Request from the marketing team

We launch campaigns with a spreadsheet of a few dozen landing pages and currently create the
short links one at a time. We need an API that creates many short links in one call.

- Up to 100 links per call is plenty.
- Some rows in our sheets are wrong. One bad row should not stop the others from being created,
  but we need to know which rows failed and why.
- Custom aliases should work the same way they do for single links.
- It must not become a way around the existing abuse protections.
