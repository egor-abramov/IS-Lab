package core.handler;

import core.dto.ImportOperationDto;
import core.dto.ItemsDto;
import core.service.ImportFileStorage;
import core.service.ImportTransactionService;
import jakarta.enterprise.context.RequestScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

@Path("/imports")
@RequestScoped
@Produces(MediaType.APPLICATION_JSON)
public class ImportHistoryHandler {
    @Inject
    ImportTransactionService transactions;
    @Inject
    ImportFileStorage files;

    @GET
    public ItemsDto<ImportOperationDto> list() {
        return transactions.history();
    }

    @GET
    @Path("/{id}/file")
    @Produces("application/yaml")
    public Response viewFile(@PathParam("id") long id) {
        return Response.ok(files.open(transactions.fileKey(id))).build();
    }
}
