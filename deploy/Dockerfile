FROM mcr.microsoft.com/dotnet/sdk:10.0 AS build
WORKDIR /src
COPY server/HabitRaid.Api/ .
RUN dotnet publish -c Release -o /out

FROM mcr.microsoft.com/dotnet/aspnet:10.0
WORKDIR /app
COPY --from=build /out/ .
RUN mkdir -p /app/keys && chown "$APP_UID" /app/keys
USER $APP_UID
ENTRYPOINT ["dotnet", "HabitRaid.Api.dll"]
